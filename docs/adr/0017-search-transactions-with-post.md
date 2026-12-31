# 0017 — Search transactions with POST, and keep the list's state in the address

- **Status:** accepted
- **Date:** 2026-12-31
- **Step:** 2.4 Transaction list: sorting, filtering, pagination

## Context

Step 1.6 built `GET /transactions?q=…`. SEC-W04 and SECURITY.md T9 say that the search text is never in a URL, because
URLs are kept in access logs (Caddy now, CloudFront and the load balancer later). Both can't be true. The plan also
leaves open where the other filters live while the page is open.

## Options considered

For the request:

| Option | Pros | Cons |
|---|---|---|
| Keep `GET`, remove query strings from the logs | No change | Has to be right in every log of every environment; one mistake leaks |
| `GET` for everything but the text, `POST` for the text | Plain lists stay a `GET` | Two ways to do the same thing, in the contract, the tests and the app |
| The HTTP method `QUERY` | Made for this: safe, with a body | OpenAPI 3.1, our generators and WAF rules don't know it yet |
| **`POST /transactions/search`** | The text can't reach a URL; the export (Step 3.1) takes the same filter | Reading needs the CSRF token; HTTP caches can't be used (we send `no-store` anyway) |

For the filters:

| Option | Pros | Cons |
|---|---|---|
| React state, copied to the address (as in IWA-2) | Immediate | Two copies that must be kept in step |
| **Only the address** | One source; reload, bookmarks and "Back" just work | Router updates are asynchronous by default, so a quick second click could undo the first |

## Decision

- `POST /transactions/search` with `{ filter, sort, page, size }` replaces `GET /transactions`. It changes nothing.
- Type, categories, period, order, page and page size are in the address, and only there. Updates use `flushSync`, so the
  next click builds on the current address. They replace the history entry: "Back" leaves the list.
- The search text is in the memory of the page. Leaving the list or reloading it forgets the text.
- Whatever makes no sense in an address is ignored, not reported.
- Custom dates are applied only if the server would accept them. While someone types 2026, browsers report the years
  2, 20 and 202.
- Caddy now writes an access log, without headers, and without query strings on sign-in paths. A test searches it for the
  search text; without a log, that test would prove nothing.

## Consequences

- `TransactionFilter` is a schema of its own, ready for the export.
- Every other access log needs the same rule for sign-in paths: CloudFront and the load balancer (Steps 6.4, 6.5).
- Editing a transaction leads back to the filtered list, but without the search text.
- A preset such as "Last month" is stored by name, so a bookmark moves with the calendar.

## Learn more

- [OWASP — Information exposure through query strings in URL](https://owasp.org/www-community/vulnerabilities/Information_exposure_through_query_strings_in_url)
- [IETF — The HTTP QUERY method](https://datatracker.ietf.org/doc/draft-ietf-httpbis-safe-method-w-body/)
- [React Router — useSearchParams](https://reactrouter.com/api/hooks/useSearchParams)
- [Caddy — log directive](https://caddyserver.com/docs/caddyfile/directives/log)
