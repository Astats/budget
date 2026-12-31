# 0016 — How the transaction form reads, sends and undoes

- **Status:** accepted
- **Date:** 2026-12-31
- **Step:** 2.3 Transactions CRUD UI

## Context

The form turns text into minor units, creates transactions safely over a bad connection, and changes them with an
`ETag`. The plan fixes React Hook Form, Zod, `bigint` amounts, `Idempotency-Key` and an "Undo" toast, but leaves the
details open.

## Options considered

For the number of decimals of a currency:

| Option | Pros | Cons |
|---|---|---|
| `Intl.NumberFormat` | No table | Follows how people write prices: 16 of our currencies differ from `java.util.Currency`, for example HUF, IDR and IQD. Amounts would be wrong by a factor of 100 or 1000 |
| dinero.js, as in IWA-2 | Maintained list | A library for one number per currency |
| **A table of the exceptions** | Same as the backend | Must follow the JDK when ISO 4217 changes |

For the idempotency key:

| Option | Pros | Cons |
|---|---|---|
| One per opened form | Simple | After a lost answer and a correction, the server refuses the key (422) |
| One per click | Never refused | Protects from nothing: a retry has another key |
| **One per content** | A retry of the same content repeats the key; a correction is a new request | A correction after a lost answer can store both versions |

## Decision

- `src/lib/money.ts` parses with `bigint`, by the rules of the locale, and refuses what is ambiguous. The locale comes
  from the loaded settings and stays the same while the form is open: "1.234" means something else in another one.
- The key belongs to the content and is forgotten once the server has confirmed it.
- Zod checks only what helps while typing. Errors from the server's `errors[]` appear at the same fields.
- The form keeps the `ETag` it was opened with, even if newer data arrives. A 412 offers "Reload", as in ADR 0015.
- Deleting asks nothing, because "Undo" restores. A message with an action stays until it is closed or replaced: a
  time limit would exclude slow users (WCAG 2.2.1). It takes the focus, since the button just pressed is gone.
- Zod runs with `jitless`. Otherwise it tries `new Function`, which violates the CSP. Lint allows importing Zod only
  through `src/lib/zod.ts`.

## Consequences

- The list shows the latest 50 transactions until Step 2.4.
- Error messages that appear on blur must fit in one line on a phone. A second line moves "Save" while it is being
  pressed, and the click is lost.

## Learn more

- [React Hook Form — useForm](https://react-hook-form.com/docs/useform)
- [Zod — jitless](https://zod.dev/api)
- [ECMA-402 — Intl.NumberFormat](https://tc39.es/ecma402/#numberformat-objects)
- [WCAG 2.2 — Timing Adjustable](https://www.w3.org/WAI/WCAG22/Understanding/timing-adjustable.html)
