# 0010 — Let `transaction` implement what `category` needs, and lock per user

- **Status:** accepted
- **Date:** 2026-12-23
- **Step:** 1.4 Categories API

## Context

Two problems came up while implementing the category rules of BUILD_PLAN §4.2.

1. **Module cycle.** A category can't be deleted while transactions use it, and `reassign` moves them.
   Both need the transactions table, but `transaction` depends on `category`, and Spring Modulith
   rejects cycles.
2. **Rules over several rows.** Unique names, the limit of 200 and "an order names every category once" can
   each be broken by two requests that both passed their check.

## Options considered

For the cycle:

| Option | Pros | Cons |
|---|---|---|
| `category` queries the transactions table itself | Least code | Hides a dependency on another module's table |
| Events | Loose coupling | "Is it in use?" needs an answer, not a notification |
| **Interface in `category`, implemented in `transaction`** | The dependency keeps its direction; easy to replace in unit tests | One indirection to follow |

For the rules:

| Option | Pros | Cons |
|---|---|---|
| Only database constraints | Always correct | Covers names, not the limit or the order; errors must be translated from constraint names |
| `SERIALIZABLE` transactions | General | Every caller needs retries |
| **Advisory lock per user** | One line at the start of each change; the checks then simply hold | A user's category changes run one after the other |

## Decision

`category` publishes `CategoryUsage`, and `transaction` implements it with bulk SQL. Every change to
categories starts with `pg_advisory_xact_lock` on a key for that user, which Postgres releases when the
transaction ends. The unique index stays as a second guard.

Smaller choices:

- **`reassign` moves deleted transactions too.** Undoing a deletion later must not bring back a
  transaction in a category that is gone. The returned count leaves them out.
- **A foreign `targetId` is 404; foreign ids in an order are 422**, the same as for any wrong list.
- **An explicit JSON `null` is a 400** for the whole API, since the contract has no nullable types. Otherwise
  `{"name": null}` in a merge patch would be ignored silently.
- **Bodies over 64 KB are a 413**, also when a chunked request doesn't announce its length.
- **Contract checks are automatic:** API tests validate every exchange against `openapi.yaml`.

## Consequences

- Creating or restoring a transaction (Step 1.5) must take the same lock in shared mode
  (`pg_advisory_xact_lock_shared`) before it checks the category. Otherwise a category can be deleted in
  between.
- `"note": null` must clear a note in Step 1.5, so that property needs an exception to the null rule.
- Uploads (Steps 3.2 and 3.3) need an exception to the 64 KB limit.
- Lists carry no version. The SPA fetches a category before it changes it, to get its `ETag`.

## Learn more

- [PostgreSQL — Advisory locks](https://www.postgresql.org/docs/18/explicit-locking.html#ADVISORY-LOCKS)
- [Spring Modulith — Fundamentals](https://docs.spring.io/spring-modulith/reference/fundamentals.html)
- [RFC 7396 — JSON Merge Patch](https://www.rfc-editor.org/rfc/rfc7396)
