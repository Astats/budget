# 0007 — Shared kernel and problem details

- **Status:** accepted
- **Date:** 2026-12-21
- **Step:** 1.1 Shared domain primitives

## Context

Step 1.1 creates what every module uses: money types, ids, the clock, the error contract (AD12) and
the request id. The error contract is a client-facing promise: the SPA translates `code`, so codes
must be stable, and SECURITY.md T10 forbids leaking internals.

## Options considered

| Question | Options | Choice |
|---|---|---|
| Domain errors | HTTP-aware exceptions (`ResponseStatusException`) / **a sealed `DomainException` hierarchy without HTTP types, mapped in `shared.web`** | Modules stay free of web types; the compiler checks that the advice maps every subclass (switch over a sealed type) |
| Codes for Spring MVC's own errors | derive from reason phrases / **an explicit status → code table** | Reason phrases change: 413 is "Content Too Large" since RFC 9110, which would silently have renamed `payload-too-large` |
| Unknown JSON property | 400 `unknown-property` / **400 `validation-failed` with `errors[{field, code: unknown-property}]`** | The contract says `errors[]` comes only with `validation-failed`; the client learns which property |
| Detail text | Spring's default `detail` / **none** | Spring's texts sometimes echo client input ("Failed to convert value 'x'"); codes carry the meaning |
| Request id | trust an incoming `X-Request-Id` / **always generate (random UUID)** | Incoming values are attacker-controlled (log forging); cross-service correlation is OpenTelemetry's job (Step 4.1) |
| UUIDv7 outside entities | `com.github.f4b6a3:uuid-creator` / **Hibernate's `UuidVersion7Strategy` behind an `IdGenerator` bean** | No new dependency (AD10 prefers Hibernate's); it ignores the session argument, so services can assign ids before saving |
| Decimal parsing | regular expressions / **a character scan + `BigDecimal` scale check** | FindSecBugs flags the patterns as ReDoS candidates; the scan is as short and has no backtracking to reason about |
| Reversed or too long `DateRange` | `IllegalArgumentException` (→ 500) / **`UnprocessableEntityException`** (422 `date-range-reversed`, `date-range-too-long`) | Well-formed input that breaks a domain rule is 422 by the API conventions |

## Decision

As in the table. The codes in use are listed in [architecture.md §4.4](../architecture.md#44-error-codes).
Unexpected exceptions are logged with their stack trace and answered with a bare
`500 internal-error`; Spring Security exceptions are re-thrown so its filters still produce 401/403.

## Consequences

- Every new domain error needs a subclass or a code, never a new status mapping in a module.
- The 64 KB request body limit (BUILD_PLAN §4.3) is not enforced yet; the advice already maps 413.
  Which step adds the limit is an open question in the tracker.
- Errors raised before the `DispatcherServlet` (Tomcat rejecting a malformed URL, Spring Security's
  401/403) don't pass through this advice. Step 1.3 adds problem+json entry points for security.
- jqwik 1.10.2 declares JUnit Platform 1.14; it runs on Platform 6.1.3 (Spring Boot's BOM). If a
  future JUnit release breaks it, pin the platform for the `test` suite or wait for jqwik.

## Learn more

- [RFC 9457 — Problem Details for HTTP APIs](https://www.rfc-editor.org/rfc/rfc9457)
- [Spring Framework — Error responses](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-ann-rest-exceptions.html)
- [RFC 9562 — UUID version 7](https://www.rfc-editor.org/rfc/rfc9562#name-uuid-version-7)
- [jqwik user guide](https://jqwik.net/docs/current/user-guide.html)
