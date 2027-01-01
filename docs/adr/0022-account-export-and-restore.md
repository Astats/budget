# 0022 — The account file is streamed out, checked as a whole, and restored in one transaction

- **Status:** accepted
- **Date:** 2027-01-01
- **Step:** 3.3 Account export and restore

## Context

A user can save the whole account as one JSON file and bring it back: into the same account, or into another one. The
file can have any content by the time it comes back. It has ids, and those must never open a way to the rows of somebody
else. A restore that stops halfway would be worse than none.

## Options considered

| Option | Pros | Cons |
|---|---|---|
| **Read and check the file entry by entry, then write in one transaction** | Errors before any write; an invalid file stops early; no database connection while the client sends | All valid entries are in memory once |
| Bind the whole body to generated classes, as elsewhere | Little code | A 20 MB body of tiny objects becomes many times larger in memory before the first check |
| Write while reading, roll back on an error | Little memory | The transaction stays open as long as a slow client sends |
| Stage it in the database as the CSV import does (ADR 0021) | Preview possible | More tables and a purge; the plan asks for no preview |

For the ids: **compare them with the user's own rows only, and give everything that is added a new id** (chosen), or
keep the ids of the file. Keeping them would fail as soon as the same file is restored into a second account, and the
failure would tell that the id exists.

## Decision

- **The export is one snapshot.** All its queries run in one read-only `REPEATABLE READ` transaction. With the usual
  `READ COMMITTED`, a transaction could refer to a category that was added after the categories were written.
- **A broken export looks broken.** The JSON generator doesn't close open brackets after an error
  (`AUTO_CLOSE_CONTENT` is off), and the connection breaks as with CSV (ADR 0020).
- **Errors.** What is wrong with one value is a 400 with its path (`transactions[12].date`). What is wrong with the file
  as a whole is a 422: `export-version-unsupported`, `export-inconsistent` (references, kinds, ids or names that occur
  twice), `export-too-large` (more than 5,000 categories), `too-many-categories`, `too-many-transactions`. More than 20 MB is a 413.
- **`replace`** soft-deletes everything, adds the rows of the file and takes over its settings.
- **`merge`** leaves the settings alone. For equal ids the newer `updatedAt` wins, for deletions too. Names of active
  categories are unique, so there are three rules more. First all own categories get their final names, then the unknown
  ones are matched, so the order in the file doesn't matter:
  - An unknown active category with the name of an existing one *becomes* that one.
  - If a newer name is taken by another category in the end, an active category keeps its old name and gets the other
    changes. A deleted one stays deleted, and the file's transactions go to the category that has the name.
  - A deleted category that an active transaction needs after the merge is replaced by the active one of the same name, or
    else becomes active again.
- **Limits:** 200 active categories and 1,000,000 transactions as everywhere, and 5,000 categories in a file, deleted
  ones included.
- **The API tag is `backup`, not `account`.** The generator makes one Java interface per tag. `transfer` implements this
  one, and `account` may not depend on `transfer`.

## Consequences

- Merging a file of *another* account twice adds its transactions twice, because added rows get new ids and the file
  still has the old ones. The UI says so. `replace` has no such problem.
- **Replacing an account with its own fresh export doubles its rows each time**, because the old rows stay as deleted ones
  and exports contain those too. 5,000 transactions are 80,000 after 4 rounds, and a file with more than about 70,000 is
  above 20 MB: it can be downloaded, but not restored. 13 categories pass the limit of 5,000 after 9 rounds. Restoring one
  and the same file again and again only adds its rows each time. An open question in BUILD_PLAN §10.
- A restore needs memory for the whole valid file. The limit of 10 imports and restores per hour and user keeps that rare.
- `Tomcat.maxSwallowSize` is now 30 MB instead of the 10 MB of ADR 0021, so that the browser gets our 413 for a file that
  is a little too large.
- The file isn't encrypted. IWA-2 encrypted its backups; here the user decides where the file is kept, and the UI says
  that it is readable.

## Learn more

- [PostgreSQL — Transaction isolation](https://www.postgresql.org/docs/18/transaction-iso.html)
- [Jackson — Streaming API](https://github.com/FasterXML/jackson-core)
- [OWASP — Insecure direct object reference prevention](https://cheatsheetseries.owasp.org/cheatsheets/Insecure_Direct_Object_Reference_Prevention_Cheat_Sheet.html)
