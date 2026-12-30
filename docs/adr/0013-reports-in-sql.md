# 0013 — Compute reports in SQL, with totals of any size

- **Status:** accepted
- **Date:** 2026-12-30
- **Step:** 1.7 Reports API

## Context

The dashboard needs totals, totals by category and totals by month. The plan asks for plain SQL. It leaves
open which parameters are required, what "the last 12 months" means on a server that doesn't know the user's
time zone, and how large a total can get.

## Decision

- **`ReportService` reads the `transactions` table itself.** Going through the transaction module would mean
  loading every row. The price: a change to that table also affects this module, which Spring Modulith can't
  see. The integration tests would.
- **`MoneyTotal` holds a `BigInteger`, not a `long`.** The test plan said that a sum can't exceed a `long`, but
  the limits allow 1,000,000 × 10^13 = 10^19, and a `long` ends at 9.2 × 10^18. Postgres already sums `bigint`
  as `numeric`.
- **`dateFrom`, `dateTo`, `kind` and `currency` are required.** A report always has a period, which also makes
  the limit of 10 years effective. The client knows the user's base currency from the settings.
- **The current month is the one in UTC.** The API knows no time zone, and transaction dates have none.
- **Items have a category's id, not its name.** The client has the categories already. A category with active
  transactions can't be deleted, so the id is always in the list.
- **Java adds the months without transactions**, which keeps the SQL to one simple `GROUP BY`.

## Consequences

- Around the turn of a month, "current" is up to 14 hours off for users far from UTC. If that matters, the
  client could send its month (open question in the tracker).
- Every request adds up all rows of the period. Step 4.3 measures whether that is fast enough.

## Learn more

- [PostgreSQL — Aggregate expressions (`FILTER`)](https://www.postgresql.org/docs/18/sql-expressions.html#SYNTAX-AGGREGATES)
- [PostgreSQL — `date_trunc`](https://www.postgresql.org/docs/18/functions-datetime.html#FUNCTIONS-DATETIME-TRUNC)
