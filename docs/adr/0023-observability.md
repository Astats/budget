# 0023 — Observe with Micrometer, and trust nothing that a client sends

- **Status:** accepted
- **Date:** 2027-01-01
- **Step:** 4.1 Observability

## Context

The plan asks for JSON logs, metrics and OpenTelemetry traces (HTTP, service, SQL, calls to the identity provider), which
must not contain personal data (SEC-A09). It leaves open how the code is instrumented, and what may enter from outside.

## Options considered

| Option | Pros | Cons |
|---|---|---|
| **Micrometer Observation, `@Observed`, `datasource-micrometer`** | One API for metrics and spans; part of Spring Boot; testable in memory | Services need an annotation; one small library for SQL |
| OpenTelemetry Java agent | No code; covers many libraries | Changes bytecode at start (conflicts with the AOT cache); another binary in the image; what it records is harder to control and test |
| Spring Modulith's observability module | Spans per module without annotations | Only for calls through a module's public API, and our services are internal |

## Decision

- **`@Observed` on every service that a controller or the sign-in calls.** The span of the HTTP request has the route of
  the controller's method as its name, so there is no second span for the controller.
- **SQL spans come from `datasource-micrometer`**, with the statement and never its parameters. Spans for connections and
  result sets are off, and so are those of Spring Security's filters (a dozen per request).
- **Calls to the provider:** the token request uses an observed `RestClient`. Spring Security has no setting for the HTTP
  client of the other two (discovery, keys). Replacing them means copying its ID token validation, so they are observed
  from outside (`budget.oidc.discover`, `budget.oidc.verify-id-token`). Since ADR 0024 the discovery uses our client too.
- **Every trace begins in the app.** An incoming `traceparent` is ignored, as `X-Request-Id` is: a client could choose ids or
  switch recording on and off.
- **Logs:** ECS JSON everywhere but in tests. One line per request with method, route, status, duration, and the ids of
  request, user and trace; never the path or the query string.
- **PostgreSQL's error details are off** (`logServerErrorDetail=false`). They contain the whole row, if row-level security
  doesn't apply to the table: an error about `users` would log the e-mail address.
- **Spans leave without exception messages and stack traces** (`RedactingSpanExporter`): Jackson's messages quote the value that
  couldn't be read. Done where all spans pass, so it covers services and libraries that come later. The type stays.
- **Labels have few values.** Routes, not paths; no user id; `budget.login.failure` has no reason, because a client can
  choose it. Import metrics count after the database commit.
- **Traces are pushed to a collector, metrics are scraped.** Grafana shows only metrics: its data source for Jaeger asks for an
  API that Jaeger 2.23 no longer has.
- **Nobody signs in to Grafana, Jaeger or Prometheus** in the local stack. They listen on the loopback address only.

## Consequences

- Phase 6 changes the collector's exporter and the sampling (`TRACING_SAMPLING`, 10% by default), not the app.
- A new service needs `@Observed`, or its SQL appears directly under the request.
- Without error details, a broken constraint is logged with its name but not the values. The request id leads to the user.
- Behind CloudFront and the load balancer, a trace still begins in the app. To join theirs, `management.tracing.propagation.consume`
  must be set, and the edge must remove the header that clients send.
- Jobs without a request, such as Spring Session's cleanup, leave traces with a single SQL span.

## Learn more

- [Spring Boot — Observability](https://docs.spring.io/spring-boot/reference/actuator/observability.html)
- [Spring Boot — Structured logging](https://docs.spring.io/spring-boot/reference/features/logging.html#features.logging.structured)
- [Micrometer — Observation](https://docs.micrometer.io/micrometer/reference/observation.html)
- [datasource-micrometer](https://jdbc-observations.github.io/datasource-micrometer/docs/current/docs/html/)
- [OpenTelemetry Collector](https://opentelemetry.io/docs/collector/)
- [OWASP — Logging](https://cheatsheetseries.owasp.org/cheatsheets/Logging_Cheat_Sheet.html)
