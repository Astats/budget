# 0014 — The SPA computes the session's end and never polls

- **Status:** accepted
- **Date:** 2026-12-31
- **Step:** 2.1 App shell, authentication flow and settings

## Context

The session cookie is `HttpOnly`, so the SPA can't see whether somebody is signed in. It must warn two minutes
before the session ends and remove the data from the screen afterwards. The session ends after 30 idle minutes
or 12 hours, and **every API request postpones the idle end**, including one that only asks for the time left.

## Options considered

| Option | Pros | Cons |
|---|---|---|
| Poll `GET /me` | Always right | Each poll extends the session: an unattended browser would stay signed in for 12 hours |
| Only react to a 401 | No timers | No warning, and the data stays on the screen of an unattended device |
| An endpoint that doesn't extend the session | Exact, also with several tabs | Works against Spring Session, which records every access |
| **Compute the end from the last `GET /me`** | No extra server code, no extension by accident | The end goes stale and must be refreshed after other calls |

## Decision

- `GET /me` returns `sessionExpiresAt`. The SPA converts it to the device's clock with the response's `Date`
  header, so a wrong clock doesn't matter.
- After any other successful call, `/me` is asked again if its answer is older than a minute. The user was
  active then, so the extension is right.
- When the end passes, the SPA drops its cache and shows the sign-in screen **without asking the server**.
- A small store outside React (`src/api/session.ts`) holds the state, because the HTTP client reports 401s to it.
  Leaving the signed-in state clears the TanStack Query cache.
- After signing in, the user always lands on the dashboard. Remembering the page would need browser storage or a
  redirect parameter, and the plan asks for neither.

## Consequences

- The warning can come up to a minute early.
- Tabs don't know about each other. An idle tab shows the sign-in screen while another one is still in use;
  signing in again is one click, because the provider's session still exists.
- The guard is a convenience, not protection. What protects the data is that every API call needs the session.

## Learn more

- [OWASP — Session Management Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Session_Management_Cheat_Sheet.html#session-expiration)
- [TanStack Query — Overview](https://tanstack.com/query/latest/docs/framework/react/overview)
- [WCAG 2.2 — Timing Adjustable](https://www.w3.org/WAI/WCAG22/Understanding/timing-adjustable.html)
- [web.dev — Back/forward cache](https://web.dev/articles/bfcache)
