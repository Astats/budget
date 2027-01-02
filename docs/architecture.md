# Architecture

> Describes the target system. Decisions are fixed in [BUILD_PLAN.md §2](../BUILD_PLAN.md#2-architecture-decisions-fixed);
> this document explains how they fit together. The agent updates it whenever the API, module layout or
> topology changes.

## 1. System context

```mermaid
flowchart LR
  U[User's browser<br/>React SPA / PWA shell] -->|HTTPS, same origin| E[Edge<br/>Caddy · CloudFront+WAF · Ingress]
  E -->|static files| S[(SPA assets<br/>Caddy image · S3)]
  E -->|/api, /oauth2, /login| A[Budget API<br/>Spring Boot 4, Java 25]
  A -->|JDBC + TLS, RLS| D[(PostgreSQL 18<br/>Compose · RDS)]
  A -->|OIDC back-channel<br/>token, JWKS| I[OIDC provider<br/>Keycloak · Cognito]
  U -->|sign-in pages| I
  A -->|OTLP| O[Telemetry<br/>Jaeger/Prometheus · X-Ray/CloudWatch]
```

One deployable backend (modular monolith), one SPA, one database. Everything the user sees comes from one
origin.

## 2. Backend

### 2.1 Modules (Spring Modulith)

| Module | Responsibility | Published API (root package) | Depends on |
|---|---|---|---|
| `shared` | Money types, ids, `Clock`, problem details, request id, tenancy (`CurrentUser`, RLS setting), idempotency keys, web/Jackson config | value types, exceptions, `CurrentUser` | — |
| `account` | Security config, OIDC login handling, users, settings, account deletion, audit log, rate limiting | event `UserRegistered`, `AuditTrail`, `SettingsBackup` | `shared` |
| `category` | Categories CRUD, ordering, reassign, default seeds | `CategoryLookup`, `CategoryNames`, `CategoryUsage` (implemented by `transaction`, ADR 0010), `CategoryBackup` | `shared`, `account` (listens to `UserRegistered` to seed) |
| `transaction` | Transactions CRUD, queries, adding many at once | `TransactionReader`, `TransactionSelection` (the list's filter), `TransactionImport`, `TransactionBackup` | `shared`, `category` (API only) |
| `reporting` | Totals, by-category, monthly (read-only SQL, ADR 0013) | nothing | `shared` (and the `transactions` table) |
| `transfer` | CSV import/export, JSON export/restore | nothing | `shared`, `account`, `category`, `transaction` (APIs only) |

Inside each module: `web` (controllers implementing generated API interfaces, DTO mapping), `internal`
(entities, repositories, SQL), and the root package (service interfaces/records other modules may use).
Cross-module reactions use Spring Modulith application events (e.g. seeding categories on
`UserRegistered`), published inside the same transaction. Deleting an account needs no event: foreign keys
cascade to everything the user owns. `account` also has a `security` package (sign-in, session, filters).

### 2.2 Request lifecycle

```
Request → RequestIdFilter (X-Request-Id, MDC) → Spring Session
  → Spring Security (absolute timeout, session user, CSRF, sign-in, authorization)
  → RateLimitFilter (Bucket4j per user) → RequestBodyLimitFilter (64 KB; uploads: 5 MB) → Controller (generated interface; Bean Validation)
  → Service (@Transactional) → JPA dialect sets app.user_id for this transaction (ADR 0008)
  → Repository (JPA with @TenantId / JdbcClient) → PostgreSQL (RLS)
  → DTO mapping → ETag header → response   |   exceptions → ProblemDetail advice
```

### 2.3 Profiles

| Profile | Purpose |
|---|---|
| `local` | Compose / `bootRun`: Keycloak, password auth to Postgres |
| `test` | Integration tests: Testcontainers, fixed clock bean override, Hibernate statistics, readable logs instead of JSON |
| `migrate` | Runs Flyway as `budget_owner` and exits (no web server) |
| `aws` | IAM DB auth via AWS Advanced JDBC Wrapper, Cognito provider details, CloudWatch metrics, OTLP to ADOT |
| `k8s` | Like `aws` but credentials via Pod Identity and config from ConfigMap/External Secrets |

## 3. Frontend

```
frontend/src/
├─ app/          router, providers (QueryClient, i18n, theme), guards, layout
├─ api/          generated schema types (build), client.ts (openapi-fetch + CSRF + ApiError), query hooks per resource
├─ features/     dashboard, transactions, categories, import-export, settings, auth (sign-in / signed-out screens)
├─ components/   shared UI (shadcn/ui-based, ported from IWA-2), form fields, money input, charts
├─ lib/          money parse/format (bigint), dates, url-state, error-code → message mapping
└─ i18n/         en.json (ported from IWA-2 and extended)
```

- Server state only in TanStack Query; query keys per resource and filter; mutations invalidate precisely
  and use optimistic updates only where rollback is simple (delete + undo).
- The ETag of each fetched resource is kept with it and sent as `If-Match`.
- The service worker stores the files of the build and nothing else. Without a connection the offline screen hides the
  app. New versions wait until the user reloads (ADR 0019).
- The dashboard is part of the first download, every other page a file of its own.
- On `401` anywhere: clear the cache, show the sign-in screen. On `412`: show "changed elsewhere" with a
  reload action.

## 4. REST API

### 4.1 Conventions

| Topic | Rule |
|---|---|
| Base path | `/api/v1` (path versioning; breaking changes → `/api/v2`) |
| Media types | Requests and responses `application/json`; `PATCH` uses `application/merge-patch+json`; errors `application/problem+json`; CSV `text/csv; charset=utf-8` |
| Naming | Plural nouns, kebab-case paths, camelCase JSON properties |
| Ids | UUIDv7 strings, server-generated |
| Dates / times | `date` = `YYYY-MM-DD`; timestamps ISO 8601 UTC with `Z` |
| Money | `amountMinor` integer (1…10^13) + `currency` (ISO 4217); totals as decimal **strings** of minor units |
| Pagination | `page` (0-based), `size` (default 50, max 500) → `{ "items": [...], "page", "size", "totalItems" }` |
| Sorting | `sort=<key>,<asc|desc>` with allow-listed keys; equal rows are ordered by id |
| Concurrency | `ETag: "<version>"` on single-resource responses; `If-Match` required on `PATCH`/`DELETE`/`PUT` of versioned resources (428 if missing, 412 if stale) |
| Idempotency | `Idempotency-Key` (UUID) on `POST /transactions` and `POST /imports/{id}/commit`; stored 24 h per user; only successes are stored (ADR 0011) |
| Errors | RFC 9457: `type` (`urn:budget:problem:<code>`), `title`, `status`, `code`, `requestId`, optional `errors[]` (`{ field, code }`) |
| Status codes | 200, 201 (+`Location`), 204, 400, 401, 403 (CSRF only), 404 (also for other users' ids), 409, 412, 413, 415, 422, 428, 429 (+`Retry-After`), 503 |
| Security | Cookie session + `X-XSRF-TOKEN` header on unsafe methods; no `userId` in any path or body |
| Caching | `Cache-Control: no-store` on all API responses |

### 4.2 Shared schemas (in `api/openapi.yaml` `components`)

`Problem`, `FieldError`, `Kind` (`income|expense`), `CurrencyCode` (pattern `^[A-Z]{3}$`),
`LocalDate` (format `date`), `AmountMinor` (int64, 1…10000000000000), `MoneyTotal` (string, pattern
`^-?[0-9]+$`), `Category`, `CategoryCreate`, `CategoryPatch`, `Transaction`, `TransactionCreate`,
`TransactionPatch`, `TransactionFilter`, `TransactionQuery`, `TransactionPage`, `Settings`, `Me`, `PeriodTotals`, `CategoryTotal`, `MonthlyTotal`,
`ImportJob`, `ImportCommit`, `AccountExport` (v1, written), `AccountExportFile` (the same, read), `RestoreResult`; headers `ETag`, `If-Match`, `Idempotency-Key`,
`Retry-After`, `X-Request-Id`.

### 4.3 Endpoints

| Method and path | Auth | Purpose |
|---|---|---|
| `GET /api/v1/info` | public | `{ apiVersion, buildVersion }` |
| `GET /oauth2/authorization/{registrationId}` | public | Starts sign-in (Spring Security), 302 to the IdP |
| `GET /login/oauth2/code/{registrationId}` | public (state-bound) | IdP callback; creates the session; 302 to `/` (`/?sign-in=failed` if it fails) |
| `POST /api/v1/auth/logout` | session + CSRF | Invalidates the session; `200 { "logoutUrl": "…" }` (IdP logout, which returns to `/signed-out`) |
| `GET /api/v1/me` | session | `{ id, displayName, email, sessionExpiresAt }` |
| `GET /api/v1/settings` | session | Settings + `ETag` |
| `PUT /api/v1/settings` | session + CSRF + If-Match | Replace settings |
| `GET /api/v1/categories` | session | All categories ordered by kind and `sortOrder` (`includeDeleted=false`) |
| `POST /api/v1/categories` | session + CSRF | Create (201) |
| `GET /api/v1/categories/{id}` | session | One category + `ETag` |
| `PATCH /api/v1/categories/{id}` | session + CSRF + If-Match | Merge-patch name/color/icon (kind is immutable) |
| `DELETE /api/v1/categories/{id}` | session + CSRF + If-Match | Soft delete (409 `category-in-use`) |
| `POST /api/v1/categories/{id}/restore` | session + CSRF | Undo delete |
| `POST /api/v1/categories/{id}/reassign` | session + CSRF | `{ targetId }` moves its transactions (same kind) → `{ movedTransactions }` |
| `PUT /api/v1/categories/order` | session + CSRF | `{ kind, ids[] }` full order for a kind (204) |
| `POST /api/v1/transactions/search` | session + CSRF | Body: `filter` (`kind`, `categoryIds`, `dateFrom`, `dateTo`, `text`), `sort`, `page`, `size`; changes nothing. A `POST`, so the text is never in a URL (ADR 0017) |
| `POST /api/v1/transactions` | session + CSRF (+ Idempotency-Key) | Create (201) |
| `GET /api/v1/transactions/{id}` | session | One transaction + `ETag` |
| `PATCH /api/v1/transactions/{id}` | session + CSRF + If-Match | Merge-patch |
| `DELETE /api/v1/transactions/{id}` | session + CSRF + If-Match | Soft delete (204) |
| `POST /api/v1/transactions/{id}/restore` | session + CSRF | Undo delete |
| `GET /api/v1/reports/totals` | session | `dateFrom`, `dateTo` (both required) → per-currency income/expense/balance |
| `GET /api/v1/reports/by-category` | session | `dateFrom`, `dateTo`, `kind` (all required) → per category and currency |
| `GET /api/v1/reports/monthly` | session | `months` (≤ 24, default 12), `currency` (required) → income vs expense per month, up to the current month in UTC |
| `POST /api/v1/imports` | session + CSRF | Multipart CSV upload (own format or Monefy, detected from the header) → `ImportJob` preview (201) |
| `GET /api/v1/imports/{id}` | session | The preview again, for 30 minutes (ADR 0021) |
| `GET /api/v1/imports/{id}/errors.csv` | session | Row errors as CSV |
| `POST /api/v1/imports/{id}/commit` | session + CSRF (+ Idempotency-Key) | `{ skipDuplicates, createMissingCategories }` → result counts |
| `DELETE /api/v1/imports/{id}` | session + CSRF | Discard a job (204) |
| `POST /api/v1/exports/transactions.csv` | session + CSRF | Body = list filter; streams CSV, newest first. A failure halfway breaks the connection (ADR 0020) |
| `GET /api/v1/account/export` | session | Streams the JSON export (§4.5 of BUILD_PLAN) from one snapshot of the database (ADR 0022) |
| `POST /api/v1/account/restore` | session + CSRF | `mode=replace|merge`, JSON file body (≤ 20 MB) → result counts. Checked as a whole, then restored in one transaction (ADR 0022) |
| `DELETE /api/v1/account` | session + CSRF | `{ "confirm": "DELETE" }` → deletes everything for the user (204) |
| `GET :8081/actuator/health/{liveness,readiness}` | management port, not exposed | Probes. Readiness: accepting requests, database reachable, all migrations of this version applied. Liveness: nothing outside the process (ADR 0024) |
| `GET :8081/actuator/prometheus` | management port, not exposed | Metrics scrape (local/k8s) |

### 4.4 Error codes

Every error body is a `Problem` with `type` = `urn:budget:problem:<code>` and the response's
`X-Request-Id` as `requestId` (`shared.web.ProblemDetailsAdvice`, ADR 0007). The SPA translates
`code`; `title` is only the English status phrase, and there is no `detail`.

| Status | `code` | When |
|---|---|---|
| 400 | `validation-failed` | Bean validation, a wrongly typed or unknown JSON property, a bad or missing query parameter or header; `errors[]` lists each field |
| 400 | `malformed-json` | Not parseable JSON, trailing content, an empty body, a body of the wrong shape |
| 401 | `unauthenticated` | No session, or it expired. Never a redirect |
| 403 | `invalid-csrf-token` | Missing or wrong `X-XSRF-TOKEN` on an unsafe method |
| 403 | `forbidden` | A path that doesn't exist outside `/api/` |
| 404 | `not-found` (or a specific `…-not-found`) | Unknown path, or a resource that doesn't exist **or belongs to another user** |
| 405 / 406 / 413 / 415 | `method-not-allowed` / `not-acceptable` / `payload-too-large` / `unsupported-media-type` | Raised by Spring MVC |
| 409 | specific, e.g. `category-name-taken`, `category-in-use` | `ConflictException` |
| 412 / 428 | `precondition-failed` / `precondition-required` | Stale / missing `If-Match` |
| 422 | specific, e.g. `unknown-currency`, `too-many-categories`, `category-kind-mismatch`, `same-category`, `category-order-mismatch`, `date-range-reversed`, `date-range-too-long` | `UnprocessableEntityException` |
| 429 | `rate-limited` | Too many requests by this user; `Retry-After` has the seconds to wait |
| 503 | `service-unavailable` | Too many exports are running (with `Retry-After`; ADR 0024). Nothing was sent |
| 500 / 503 | `internal-error` / `service-unavailable` | Anything unexpected (logged with stack trace, nothing in the body) |
| other 4xx / 5xx | `bad-request` / `internal-error` | Fallback |

`errors[].code` values: `required`, `too-small`, `too-large`, `invalid-size`, `invalid-format`,
`invalid-type`, `unknown-property`, `invalid` (an unknown enum value or any other constraint). `errors[].field` is a JSON path
(`items[2].date`) or the parameter/header name.

## 5. Sign-in flow (BFF)

```mermaid
sequenceDiagram
  participant B as Browser (SPA)
  participant E as Edge (CloudFront/Caddy)
  participant A as API (Spring Security)
  participant I as IdP (Cognito/Keycloak)
  B->>E: GET /api/v1/me
  E->>A: forward
  A-->>B: 401 problem+json
  B->>E: navigate /oauth2/authorization/cognito
  E->>A: forward
  A-->>B: 302 to IdP /authorize (code, PKCE S256, state, nonce)
  B->>I: sign in (IdP pages)
  I-->>B: 302 /login/oauth2/code/cognito?code&state
  B->>E: GET callback (session cookie, SameSite=Lax)
  E->>A: forward
  A->>I: POST /token (code + verifier + client secret)
  I-->>A: ID token (+ access token)
  A->>A: validate ID token, upsert user, rotate session id
  A-->>B: 302 / + Set-Cookie __Host-SESSION (HttpOnly) + XSRF-TOKEN
  B->>E: GET /api/v1/me (cookie)
  E->>A: forward
  A-->>B: 200 { id, displayName, sessionExpiresAt }
```

The access and refresh tokens are discarded after the callback; the session keeps only the user (ADR 0009).
The provider is contacted at the first sign-in, not at startup.

## 6. Deployment topologies

### 6.1 Local (Docker Compose — Phase 0–4)

```
https://localhost:8443 ─▶ caddy (SPA files, headers, CSP)
                           ├─ /api, /oauth2, /login, /logout ─▶ app:8080 (profile local)
                           └─ (management port 8081 not proxied)
app ─▶ postgres:5432 (budget_app)      migrate (one-shot, budget_owner) ─▶ postgres
app ─▶ keycloak.localhost:8180 (realm budget, network alias)
browser ─▶ http://keycloak.localhost:8180 (Keycloak sign-in pages, same issuer URL)
optional profile "observability" (pages on the loopback address only):
  app ─OTLP▶ otel-collector ─▶ jaeger (:16686)     grafana (:3000) ─▶ prometheus (:9090) ─scrape▶ app:8081
```

**Issuer mismatch (solved in Step 0.5):** the browser and the backend must see Keycloak under the **same
issuer URL**, or ID-token validation fails (`iss` differs). Keycloak's hostname is fixed to
`http://keycloak.localhost:8180` (`KC_HOSTNAME`) and it listens on 8180 inside the network too.
Browsers resolve every `*.localhost` name to the loopback address, which reaches the published port;
inside the Compose network the alias `keycloak.localhost` points at the Keycloak container. So
`OIDC_ISSUER_URI` is the same string for both. `pnpm stack:smoke` checks it from both sides. See
ADR 0005.

During frontend development, `pnpm dev` (Vite 5173) proxies the same paths to `bootRun` on 8080.

### 6.2 AWS staging (ECS Fargate — Phases 5–6)

```mermaid
flowchart TB
  subgraph Global
    CF[CloudFront<br/>+ WAF + response headers policy]
    COG[Cognito user pool<br/>managed login]
  end
  subgraph VPC["VPC (2 AZs)"]
    subgraph Public subnets
      T1[Fargate task app<br/>ARM64, public IP,<br/>SG: inbound only from ALB SG]
      T2[Fargate task migrate<br/>one-off]
    end
    subgraph Private subnets
      ALB[Internal ALB]
      RDS[(RDS PostgreSQL<br/>IAM auth, KMS)]
    end
  end
  S3[(S3 SPA bucket<br/>OAC only)]
  U[Browser] --> CF
  CF -->|default| S3
  CF -->|/api/* /oauth2/* /login/oauth2/*<br/>VPC origin| ALB --> T1
  T1 --> RDS
  T2 --> RDS
  T1 -->|internet via IGW| COG
  U --> COG
  T1 -.->|logs, metrics, traces| CW[CloudWatch / X-Ray]
  T1 -.->|pull image| ECR[ECR]
  T1 -.->|secrets| SM[Secrets Manager]
```

Production-grade variant (documented in an ADR, not built by default): tasks in private subnets with NAT
gateways or VPC interface endpoints, Multi-AZ RDS, two or more tasks across AZs, deletion protection, a
separate AWS account.

### 6.3 Kubernetes (Phase 7)

- **kind (local):** ingress-nginx → Service → Deployment (2 replicas) ; Postgres and Keycloak as dev-only
  in-cluster workloads; Argo CD syncing from Git.
- **EKS:** CloudFront → VPC origin → internal ALB created by the AWS Load Balancer Controller (Ingress) →
  pods on Graviton managed nodes in private subnets (egress via NAT/endpoints for this phase) → the same
  RDS (separate database `budget_k8s` or schema); secrets via External Secrets; AWS access via Pod
  Identity; Argo CD deploys; HPA + PDB; NetworkPolicies (VPC CNI network policy support enabled).

## 7. Configuration (environment variables)

| Variable | Example | Notes |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | `local` / `aws` / `k8s` / `migrate` | |
| `DB_URL` | `jdbc:postgresql://postgres:5432/budget` (`jdbc:aws-wrapper:postgresql://…` on AWS) | |
| `DB_USERNAME` | `budget_app` | |
| `DB_POOL_SIZE` | `10` | Connections per instance. All instances, also the extra ones during a deployment, must fit into `max_connections` (ADR 0024) |
| `DB_PASSWORD` | (local only) | AWS uses IAM auth; `migrate` uses the RDS master secret |
| `OIDC_REGISTRATION_ID` | `keycloak` / `cognito` | Part of callback URLs |
| `OIDC_ISSUER_URI` | `http://keycloak.localhost:8180/realms/budget` / `https://cognito-idp.<region>.amazonaws.com/<poolId>` | |
| `OIDC_CLIENT_ID` / `OIDC_CLIENT_SECRET` | | Secret from Secrets Manager / External Secrets |
| `OIDC_LOGOUT_STYLE` | `oidc` / `cognito` | Which logout URL builder to use |
| `PUBLIC_BASE_URL` | `https://localhost:8443` / `https://budget.example.com` | Used for redirect and logout URLs |
| `TRUSTED_PROXIES` | CIDRs of the edge | Which `X-Forwarded-*` to trust. Not used yet: public URLs come from `PUBLIC_BASE_URL` (ADR 0009) |
| `RATE_LIMIT_PER_MINUTE` | `300` | Per user and app instance. Imports and restores: also 10 per hour (fixed) |
| `SESSION_IDLE_MINUTES` / `SESSION_ABSOLUTE_HOURS` | `30` / `12` | |
| `TRACING_EXPORT_ENABLED` | `true` / `false` | Sends traces; off by default |
| `OTEL_EXPORTER_OTLP_ENDPOINT` | `http://otel-collector:4318` | Where to, over HTTP |
| `TRACING_SAMPLING` | `0.1` | Share of requests that are traced; `1` in the local stack |
| `JAVA_TOOL_OPTIONS` | `-XX:MaxRAMPercentage=60` | Set by the deployment, which also sets the memory limit (1 GB locally). Everything else is in the image (ADR 0024) |

All variables are validated at startup (`@ConfigurationProperties` + `@Validated`); the app fails fast
with messages that name variables, never values.

## 8. Observability

- **Logs:** JSON (ECS format) to stdout; fields `@timestamp`, `log.level`, `message`, `trace.id`,
  `span.id`, `request.id`, `user.id` (internal UUID). One line per request (`RequestLogFilter`) with `http.*` (method, route
  template, status) and `event.duration` (ns).
  Collected by Docker (local), `awslogs`/FireLens (ECS), Container Insights/Fluent Bit (EKS).
- **Metrics:** Micrometer — HTTP server (route template tags), JVM, Hikari, Spring Session, custom
  `budget.*`. Prometheus scrape locally/k8s; CloudWatch on ECS (via the ADOT collector or the CloudWatch
  registry — chosen in the AWS design).
- **Traces:** OpenTelemetry (HTTP, services with `@Observed`, JDBC, calls to the IdP; ADR 0023) → OTLP → Jaeger (local) / X-Ray (AWS).
- **SLO targets (staging):** availability 99.5% monthly (5xx-based), list p95 < 300 ms, dashboard
  p95 < 500 ms. Alarms derive from these.

## 9. Architecture decision records

New decisions go into [`docs/adr/`](adr/) (template `0000-template.md`). Expected ADRs during the build
(the agent writes them in the named step):

| Step | ADR topic |
|---|---|
| 0.1 | 0001 Record architecture decisions |
| 1.2 | How `app.user_id` is set per transaction |
| 1.3 | What the session keeps after sign-in |
| 1.4 | Category rules across modules and rows |
| 1.6 | JPA Specification vs `JdbcClient` for the list query |
| 2.1 | How the SPA notices that the session ended |
| 2.2 | How the SPA changes categories: versions, optimistic order |
| 2.3 | The transaction form: decimals, idempotency keys, undo |
| 2.6 | Offline screen, updates and the service worker |
| 4.1 | How the code is observed, and what may enter from outside |
| 4.2 | Connection pool sizing with virtual threads; JVM memory flags |
| 5.3 | Staging networking without NAT vs production-grade networking |
| 6.1 | Image signing (cosign) or not |
| 6.4 | TLS termination at CloudFront vs end-to-end TLS; ADOT sidecar vs Application Signals |
| 6.6 | Who owns the running image version: Terraform or the deploy workflow |
| 7.2 | Image updates in GitOps: CI PR vs Argo CD Image Updater |
| 7.5 | ECS Fargate vs EKS for this app |
