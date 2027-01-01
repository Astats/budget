# 0021 — A CSV import is staged in the database, then committed as a whole

- **Status:** accepted
- **Date:** 2026-12-31
- **Step:** 3.2 CSV import

## Context

The user must see what is in a file before anything changes, and an import is all or nothing. So something has to
remember the file between two requests, which can reach different instances of the app. The file is financial data from
an unknown source: it may be large, malformed or malicious, and it must not stay around.

## Options considered

| Option | Pros | Cons |
|---|---|---|
| **Keep the checked rows in PostgreSQL** | Any instance can commit; row-level security; one transaction | Rows are written twice; somebody must delete them |
| Send the file again to commit it | Nothing to keep | The second file may be another one; parsed twice |
| Keep it in the session or in memory | Simple | Large sessions; lost when an instance stops |
| Keep the file in object storage (S3) | Good for very large files | Another store with financial data; too much for 5 MB |

## Decision

- **An upload is checked at once, and only its rows are kept**, for 30 minutes (`import_jobs`, `import_rows`). The file
  itself is never on a disk: Tomcat keeps up to 5 MB in memory (`file-size-threshold`).
- **Two readers, one row type.** The first row decides between our format and Monefy's. After that, nothing knows which it
  was. The type that the browser declares is ignored.
- **Never guess.** An impossible date, digits in groups (`1,000.00`) or too many cells are errors of the row. Monefy files
  with the delimiter `,` are the exception for groups: Monefy writes `"2,500"`, and its decimals have a point, so a comma
  between strict groups of three can only separate thousands. Anything else, such as `1,00` or `0,500`, stays an error.
- **The commit is one transaction.** It locks all imports of the user, so two commits run one after the other, and
  looks for duplicates again: the same file may have been imported since the preview. That happens before the first row is
  added, so equal rows within a file are no duplicates of each other.
- **Many rows are one JSON parameter** (`jsonb_to_recordset`), 1,000 at a time, instead of one statement each.
- **Expired imports are deleted by a scheduled job that has no user.** A second policy (V6) lets a transaction *without* a
  user see and delete expired jobs, and nothing else. It needs neither a `SECURITY DEFINER` function nor another role. The
  rows go with the job, because foreign key actions aren't subject to row-level security.
- **The CSRF token is accepted only from the header.** Spring Security's handler also looks for a form field. For that,
  Tomcat would read a whole upload into memory before anybody knows who sends it.
- **`IdempotencyKeys` moved to `shared.idempotency`**, because two modules use it now.

## Consequences

- An instance needs up to 5 MB of memory for each upload at the same time, and a little for the rows being read. A row
  has at most 1,000 cells (`CellLimitReader`), because the parser makes an object of each. The limit of 10 uploads per hour and user keeps
  that rare.
- `Tomcat.maxSwallowSize` is 10 MB: a refused upload of up to that size is still read, so that the browser gets our 413
  and not a broken connection. A larger one may still see the broken connection. The SPA checks the size first.
- Every instance runs the purge every 5 minutes. That several do so at once is harmless.
- Until the purge has run, up to 5 minutes after the end, expired rows are in the database, but no request can reach them.
- Imported rows get new ids. So the ids of a file from another account stay unknown, and rows are compared by their values
  too. Two transactions that are really different but equal in all values count as duplicates then. The preview shows them,
  and the user can import them anyway.

## Learn more

- [PostgreSQL — Row security policies](https://www.postgresql.org/docs/18/ddl-rowsecurity.html)
- [PostgreSQL — JSON processing functions](https://www.postgresql.org/docs/18/functions-json.html)
- [Spring — Multipart](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-servlet/multipart.html)
- [OWASP — File upload](https://cheatsheetseries.owasp.org/cheatsheets/File_Upload_Cheat_Sheet.html)
- [Apache Commons CSV](https://commons.apache.org/proper/commons-csv/)
