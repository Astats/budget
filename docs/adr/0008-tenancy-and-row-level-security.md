# 0008 — Set `app.user_id` in the JPA dialect, for every transaction

- **Status:** accepted
- **Date:** 2026-12-23
- **Step:** 1.2 Database schema, Flyway and tenancy

## Context

AD6 asks for two independent guards: Hibernate's `@TenantId` and Postgres row-level security (RLS)
with policies on `current_setting('app.user_id')`. Something has to set `app.user_id` in every
transaction that touches user data. Forgetting it must hide data, never expose it, and the value must
not survive on a pooled connection.

## Options considered

| Option | Pros | Cons |
|---|---|---|
| Aspect around `@Transactional` | Familiar | Order relative to the transaction aspect matters; misses `TransactionTemplate` and self-invocation |
| `TransactionExecutionListener.afterBegin` | Small, official callback | Runs after the transaction is bound to the thread; if it throws, nobody cleans up |
| Setting it when a connection leaves the pool | Also covers code without a transaction | Session-wide setting: needs a reliable reset, or it leaks to the next user |
| **`JpaDialect.beginTransaction`** | Called for every transaction the manager starts, JPA and `JdbcClient` alike; if it fails, the manager rolls back and closes | Replaces Boot's `JpaVendorAdapter` bean (four lines) |

## Decision

`RowLevelSecurityJpaDialect` runs `SELECT set_config('app.user_id', ?, true)` right after the
transaction begins, with the id from `CurrentUser` (the security context only). `is_local = true`
makes Postgres drop it at commit or rollback. Without a user nothing is set, and the policies hide
every row. Hibernate then uses the all-zero UUID as tenant, because it needs one to open a session.

Details that differ from, or add to, the plan:

- `statement_timeout = 5s` is set in the role script, not in `V5__rls.sql`: `budget_owner`, which
  runs Flyway, may not alter another role.
- `import_rows` has its own `user_id` (with a composite foreign key to the job), so it is protected
  like every other user-owned table.
- `audit_log` accepts entries without a user (failed sign-in) and is append-only for the app.
- The app can read but not change `flyway_schema_history`.
- `user_settings` has no `@TenantId`: its primary key is the user id.
- Tests create Postgres with the role script Compose uses, and connect as `budget_app`.

## Consequences

- One extra round trip per transaction with a signed-in user.
- SQL outside a transaction sees no user-owned rows. Reads need `@Transactional` too.
- `FORCE` also binds `budget_owner`: a migration that changes user data must set `app.user_id` per
  user, or lift `FORCE` inside its transaction. Otherwise it silently updates 0 rows.
- Scheduled jobs that work across users (purging imports and idempotency keys) see nothing as
  `budget_app`. They need their own solution (tracker open question).
- **The trigram index on `note` is not used by the app.** Under RLS, Postgres evaluates only
  "leakproof" operators before the policy, and `ILIKE` is not one. Measured with 50,000 rows per user:
  38 ms by filtering the user's rows, against under 1 ms with the index as superuser. Decide in Step 1.6.
- A database created before this step lacks the timeout. Recreate the volume, or run once as
  `postgres`: `ALTER ROLE budget_app SET statement_timeout = '5s'`.

## Learn more

- [PostgreSQL — Row Security Policies](https://www.postgresql.org/docs/18/ddl-rowsecurity.html)
- [PostgreSQL — `set_config`](https://www.postgresql.org/docs/18/functions-admin.html#FUNCTIONS-ADMIN-SET)
- [PostgreSQL — Rules and privileges (leakproof functions)](https://www.postgresql.org/docs/18/rules-privileges.html)
- [Hibernate ORM — Multitenancy](https://docs.jboss.org/hibernate/orm/7.4/userguide/html_single/Hibernate_User_Guide.html#multitenacy)
