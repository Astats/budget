# 0011 — Store idempotency keys in the same transaction as their effect

- **Status:** accepted
- **Date:** 2026-12-27
- **Step:** 1.5 Transactions API

## Context

A client whose `POST /transactions` times out can't know whether it worked. With an `Idempotency-Key` it
can repeat the request safely (AD11). Three things were open:

1. How a key and its transaction stay consistent when the app crashes in between.
2. What a second request gets while the first is still running.
3. Who deletes keys after 24 hours. Row-level security hides other users' rows from `budget_app`, so one
   job for everyone isn't possible with that role.

## Options considered

For consistency:

| Option | Pros | Cons |
|---|---|---|
| Commit the key as "running" first, then do the work | A second request sees the state at once | A crash leaves a key that blocks retries; needs a recovery rule |
| **Key, transaction and response in one database transaction** | All or nothing; nothing to recover | A second request has to wait for the first |

For expired keys:

| Option | Pros | Cons |
|---|---|---|
| `SECURITY DEFINER` function | One job cleans everything | Code that bypasses row-level security |
| A separate database role for purging | Explicit | Another credential and process, for a few rows |
| **Each user's requests delete that user's expired keys** | No special rights, no scheduler | The last keys of an inactive user stay |

## Decision

The key is inserted first, in the transaction that creates the row, with `ON CONFLICT DO NOTHING`. If
another transaction has inserted the same key and not finished, Postgres makes us wait for its outcome.
After its commit we return the stored response; after its rollback we do the work. We wait at most 2 seconds
(`lock_timeout`), then answer 409 `idempotency-in-progress`.

Every request with a key first deletes the user's keys that are older than 24 hours.

Smaller choices:

- **Only successes are stored.** An error rolls the key back, so a corrected request may use it again.
- **"The same request" means the same content**, not the same bytes: the hash covers the parsed values.
- **A retry gets the original response**, including its `ETag`, even if the transaction has changed since.
- **An unknown category in a body is 404 `category-not-found`.** Its own code tells the client which of the
  two ids in a `PATCH` was wrong.
- **`"note": null` becomes an empty string while the JSON is read** (`TransactionPatchMixin`), so an absent
  note stays distinguishable without `JsonNullable` and its library.
- **JSON is read strictly for the whole API:** no fractions or strings as integers, no timestamps as dates.
- **The limit of 1,000,000 transactions isn't exact.** Simultaneous requests can exceed it by a few.

## Consequences

- An inactive user keeps the keys of their last day, with copies of those transactions. They are under
  row-level security and are deleted with the account.
- A waiting request holds a database connection for up to 2 seconds. The rate limit bounds how many.
- Stored responses are JSON of a Java record. After renaming one of its properties, retries of requests made
  before the deployment fail for 24 hours.
- Step 3.2 (import commit) can use the same class, but must first make it reachable from `transfer`. Import
  jobs need their own answer to the purge question.

## Learn more

- [PostgreSQL — INSERT … ON CONFLICT](https://www.postgresql.org/docs/18/sql-insert.html#SQL-ON-CONFLICT)
- [PostgreSQL — lock_timeout](https://www.postgresql.org/docs/18/runtime-config-client.html#GUC-LOCK-TIMEOUT)
- [IETF draft — The Idempotency-Key HTTP Header Field](https://datatracker.ietf.org/doc/draft-ietf-httpapi-idempotency-key-header/)
