# 0012 — Build the transaction list query with JdbcClient

- **Status:** accepted; since ADR 0017 the request is `POST /transactions/search`
- **Date:** 2026-12-30
- **Step:** 1.6 Transaction queries

## Context

`GET /transactions` has five optional filters, eight sort orders and pages. The SQL therefore differs from
request to request, which is where SQL injection usually comes from. Sorting by category needs the
category's name, which belongs to another module.

## Options considered

| Option | Pros | Cons |
|---|---|---|
| JPA `Specification` | Composable; type-safe with the metamodel | Verbose; needs an association to categories, which the entity avoids on purpose; the SQL is only visible at runtime |
| One fixed statement with `(:kind IS NULL OR kind = :kind)` | No SQL is put together | One plan has to fit all filters, so indexes are used badly |
| **`JdbcClient` with SQL fragments** | The SQL is readable, and `EXPLAIN` can run on exactly that statement | We have to make sure ourselves that only constants become SQL |

## Decision

`TransactionSearch` puts the statement together from constants in that class. Every value from the request
is a bind parameter. Sort orders are an enum in the contract and an exhaustive `switch` in the code, so an
unknown one can't get as far as the SQL.

Smaller choices:

- **Every order ends with the id**, in the same direction. Otherwise Postgres may order equal rows
  differently for each page, and a transaction could be on two pages or on none.
- **Two statements, not a window function.** `count(*) OVER ()` returns no total for a page after the last
  one. If the count shows that the page is empty, the second statement is skipped.
- **The query reads the `categories` table directly**, only when sorting by category. Asking the category
  module for names would mean sorting in memory, or passing the order back into the SQL.
- **One date without the other is allowed.** The limit of 10 years applies when both are given.
- **An unknown or foreign category matches nothing** instead of being an error.

## Consequences

- The two statements can see different data if a transaction is added in between. The total is then off by
  one until the next request.
- Late pages cost more, because Postgres reads and skips everything before them: 6 ms for the last page of
  10,000, against 0.1 ms for the first.
- `amount` compares minor units across currencies, so 100 JPY sorts next to 1.00 EUR.
- Spring also accepts an enum's Java name (`sort=DATE_DESC`), which the contract doesn't mention.
- The trigram index on `note` stays unused (ADR 0008). Searching 10,000 transactions takes about 5 ms
  without it. For 50,000 notes the index is twice as large as the table and makes inserting them
  12 times slower (1,162 ms against 94 ms). Whether to drop it is an open question in the tracker.

## Learn more

- [Spring — JdbcClient](https://docs.spring.io/spring-framework/reference/data-access/jdbc/core.html#jdbc-JdbcClient)
- [PostgreSQL — LIMIT and OFFSET](https://www.postgresql.org/docs/18/queries-limit.html)
- [PostgreSQL — Using EXPLAIN](https://www.postgresql.org/docs/18/using-explain.html)
