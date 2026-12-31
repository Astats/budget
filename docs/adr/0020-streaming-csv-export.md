# 0020 — The CSV export is streamed, and breaks off visibly when it fails

- **Status:** accepted
- **Date:** 2026-12-31
- **Step:** 3.1 CSV export

## Context

An export can have any number of rows, and must not need memory for all of them. So the server sends rows while it
reads them. Then the status 200 is on its way before the last row was read, and an error can't become a problem
response any more. The plan leaves open what happens then.

Streaming also exposed a trap. Spring Session saves the session when a response begins. Its transaction manager doesn't
know the transactions of JPA's: called within one, it takes over the connection and **commits** the outer transaction.
PostgreSQL then drops the cursor, and every export of more than 500 rows failed with `portal "C_1" does not exist`.

## Options considered

| Option | Pros | Cons |
|---|---|---|
| **Stream, and break the connection on failure** | Little memory; browser and `fetch` report an error | No reason in the response, only in the log |
| Stream, and end normally | Simple | Half a file looks like a whole one |
| Write a temporary file first, then send it | Real error responses; no connection held while sending | Financial data on the disk of a container; slow start |
| Read pages, each in its own transaction | No long transaction | A change in between can skip or repeat rows |

## Decision

- **Rows are read with a cursor**, 500 at a time, in one read-only transaction, and written at once.
- **A failure after the beginning breaks the connection** (`BrokenResponseResolver`). A response that ends normally is
  complete; the contract says so. Caddy passes the break on to the browser (checked by hand). CloudFront and the load
  balancer must do so too.
- **The response begins before the transaction** (`flushBuffer()`; Spring ignores `flush()` on the body's stream). So the
  session is saved outside of it.
- **Using the session within another transaction is an error** (`SecurityConfig`), instead of a silent commit. This
  protects every later feature, not only the export.
- **`DATA_EXPORTED` is recorded before the first byte.** An export that breaks off has given out data too.
- **A cell gets an apostrophe in front if a spreadsheet could take it for a formula**, or if it already begins with an
  apostrophe in that place, so that the import can undo it without guessing.
- **List and export share `TransactionSelection`** and its SQL, so they can't disagree about a filter.

## Consequences

- An export holds a database connection until the client has received it, at most 2 minutes
  (`spring.mvc.async.request-timeout`; measured with clients that read slowly). Several slow clients could occupy the pool. The rate limit makes that harder, but
  doesn't exclude it: see the open question for Step 4.2.
- `statement_timeout` (5 s) counts for each batch of 500 rows, not for the export.
- **The escaping protects only if the spreadsheet splits at commas.** Excel uses the separator of the Windows region, a
  semicolon in much of Europe. Opened by double click there, the note `x;=1+1` becomes two cells, the second one a
  formula. Quoting doesn't help, because Excel ignores quotes in the middle of a cell. Import the file with "Data → From
  Text/CSV" and choose the comma.
- The SPA holds the file in memory as a `Blob` before it saves it. The memory test covers the server only.
- The file always has the newest transactions first, whatever the order of the list.

## Learn more

- [pgJDBC — Getting results based on a cursor](https://jdbc.postgresql.org/documentation/query/#getting-results-based-on-a-cursor)
- [Spring — Asynchronous requests](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-ann-async.html)
- [OWASP — CSV injection](https://owasp.org/www-community/attacks/CSV_Injection)
- [RFC 4180 — CSV](https://www.rfc-editor.org/rfc/rfc4180)
