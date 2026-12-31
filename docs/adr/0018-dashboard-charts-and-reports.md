# 0018 — Dashboard: charts in one currency, each with a table

- **Status:** accepted
- **Date:** 2026-12-31
- **Step:** 2.5 Dashboard

## Context

The plan fixes Recharts and asks for text alternatives. It leaves open what the charts do with several
currencies, how a library of 122 KB (gzip) fits the budget for the initial download (250 KB, Step 2.6), and how
cached reports learn that a transaction changed. ADR 0013 left open whether the client should send its month to
`/reports/monthly`, because the server uses UTC.

## Options considered

For a user far from UTC, around the turn of a month:

| Option | Pros | Cons |
|---|---|---|
| **Keep the month in UTC** | Nothing to change; the months follow the same rule for everyone | For some hours the chart already has, or still lacks, the newest month |
| Send the client's month | Chart and totals always agree | Another parameter to validate, document and test, for a difference that goes away by itself |

## Decision

- **Charts show only the base currency**, and their headings name it. We have no exchange rates, and
  bars of different currencies can't be compared. The totals show every currency.
- **Each chart has a table with the exact amounts.** The drawing is one image with a summary, and can't be focused.
  Only the bars' sizes come from floats.
- **Bars of categories have one color.** The categories' own colors are the user's choice, so they can be alike or too
  light. They are only next to the names in the table. After 8 categories the chart adds up the rest, the table doesn't.
- **Recharts is loaded separately**, after the page. If that fails, a sentence replaces the drawing.
- **The cache keys of reports start with that of transactions.** Whatever outdates the lists outdates the reports.
- **A failed refresh replaces the report by the error.** Amounts from before a change would look current.
- **The period is in the address**, as the list's filters are.
- **The current month stays the one in UTC.**

## Consequences

- Users who mostly use another currency than their base currency see empty charts until they change it in Settings.
- A new kind of change to transactions, such as an import, only has to outdate `TRANSACTIONS_KEY`.
- Around the turn of a month, a transaction can be in the totals but not in the chart yet, for at most 14 hours.

## Learn more

- [React — lazy](https://react.dev/reference/react/lazy)
- [TanStack Query — Query invalidation](https://tanstack.com/query/latest/docs/framework/react/guides/query-invalidation)
- [W3C — Complex images](https://www.w3.org/WAI/tutorials/images/complex/)
