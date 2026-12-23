# 0009 — Keep only the user in the session, not the provider's tokens

- **Status:** accepted
- **Date:** 2026-12-23
- **Step:** 1.3 Authentication, sessions and the `account` module

## Context

AD7 asks for a backend-for-frontend: the browser holds a session cookie and never sees a token. The plan
says the tokens "stay in the server-side session". The app calls no API on behalf of the user, so after
sign-in it has no use for an access or refresh token. Sessions live in PostgreSQL, so whatever a session
holds is written to the database and its backups.

## Options considered

| Option | Pros | Cons |
|---|---|---|
| Spring Security's default (authorized clients in memory) | No code | Keeps every user's tokens in memory with no expiry; lost and inconsistent with more than one instance |
| Authorized client in the session | What the plan's wording suggests | Writes access and refresh tokens, and the client registration **including the client secret**, to the database |
| **Discard access and refresh tokens** | Nothing to steal or refresh | An API call on behalf of the user would need this changed |

## Decision

A no-op `OAuth2AuthorizedClientRepository` drops the access and refresh tokens. The session holds only the
signed-in user, which includes the validated ID token.

Other choices made in this step:

- **Logout without `id_token_hint`.** `POST /api/v1/auth/logout` returns the provider's logout URL to
  the browser. The hint would put a token in that URL. Without it, Keycloak asks the user to confirm.
  The provider then returns to `/signed-out`.
- **Provider metadata is loaded lazily.** The app starts, and existing sessions keep working, while the
  provider is down. Only new sign-ins fail, with a redirect to `/?sign-in=failed`.
- **Redirect URLs come from `PUBLIC_BASE_URL`**, never from `Host` or `X-Forwarded-*`. So
  `TRUSTED_PROXIES` isn't needed yet.
- **Spring Session has its own transaction manager.** The JPA one asks for the current user when a
  transaction starts (ADR 0008). The current user comes from the session, so loading a session through
  it would recurse.
- **`CurrentUser.callAs`** runs code as a given user where there is no security context yet: during
  sign-in, and when an expired session is audited. An architecture test limits it to the `account` module.
- **First sign-in uses two transactions.** The first finds or creates the user; the second, running as
  that user with the row locked, creates settings and publishes `UserRegistered`. If the second fails,
  the next sign-in repeats it. Categories are seeded exactly once, also with two sign-ins at a time.
- **`UserRegistered` is handled synchronously** in the publisher's transaction. There is no
  `AccountDeleted` event: foreign keys with `ON DELETE CASCADE` remove everything the user owns.
- **The e-mail is stored only if `email_verified` is true**, and the user info endpoint isn't called.
- **Rate limits are counted in memory, per instance** (Bucket4j).
- **Refused requests (401/403) aren't audited.** Anyone could otherwise fill the audit table.

## Consequences

- A stolen database backup contains ID tokens (short-lived, identity only) but no token that opens anything
  at the provider. Session rows themselves are still sensitive until they expire.
- Disabling a user at the provider doesn't end their session here: it lasts up to 30 minutes idle or 12
  hours in total.
- With N instances a user can make up to N times the limit. Revisit if that matters (Bucket4j has a
  PostgreSQL backend); the WAF limits by IP address on AWS.
- Requests without a session aren't rate limited by the app. That is the edge's job (Step 6.5).
- Signing out of Keycloak takes one extra click.
- The Cognito logout URL is unit-tested only, until Step 6.3 has a real user pool.

## Learn more

- [Spring Security — OAuth 2.0 Login](https://docs.spring.io/spring-security/reference/servlet/oauth2/login/index.html)
- [Spring Security — CSRF for single-page applications](https://docs.spring.io/spring-security/reference/servlet/exploits/csrf.html#csrf-integration-javascript-spa)
- [Spring Session — JDBC](https://docs.spring.io/spring-session/reference/configuration/jdbc.html)
- [OpenID Connect RP-Initiated Logout](https://openid.net/specs/openid-connect-rpinitiated-1_0.html)
- [Cognito — logout endpoint](https://docs.aws.amazon.com/cognito/latest/developerguide/logout-endpoint.html)
- [IETF draft — OAuth 2.0 for Browser-Based Applications](https://datatracker.ietf.org/doc/draft-ietf-oauth-browser-based-apps/)
