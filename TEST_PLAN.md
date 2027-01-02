# Budget Cloud — Test Plan for AI Coding Agents

> **Companion to [BUILD_PLAN.md](BUILD_PLAN.md).** BUILD_PLAN says *what* to build; this file says *how to
> test it*. A step is "done" only when the tests required for it in [§10](#10-tests-required-per-build-step)
> exist and pass. If this file and BUILD_PLAN conflict, stop and ask the human.

---

## 0. Rules for the agent

1. **Test first where it pays off:** money parsing, domain rules, tenancy/RLS, CSV, export/restore,
   authorization and every bug fix — write the failing test before the implementation.
2. **Every bug fix starts with a regression test** named after the bug:
   `@DisplayName("regression: PATCH without note cleared the note")`.
3. **Test behaviour through public interfaces:** HTTP API, service API of a module, rendered UI, database
   state. Don't test private methods or framework internals.
4. **Deterministic tests:** no real network outside Testcontainers/Compose, injected `Clock` (never
   `Instant.now()` in code under test), seeded randomness (jqwik seeds reported), no `Thread.sleep` —
   use Awaitility / Playwright web-first assertions.
5. **No test backdoors in production code.** Test-only beans live in `src/test*`; the frontend's E2E hooks
   (if any) exist only in a `--mode e2e` build and a build check proves they are absent from production.
   Never add "test" endpoints to the API.
6. **Never weaken security to make a test pass** (no disabling CSRF, RLS, CSP or TLS in tests that verify
   behaviour; integration tests run with the production security configuration).
7. **Real dependencies over mocks for integration:** Postgres and Keycloak run in Testcontainers; mock only
   at the edges you don't own and can't run (AWS APIs → don't call them in tests at all; IdP → Keycloak
   container).
8. **Fast feedback targets:** `test` (unit) < 30 s; `integrationTest` < 4 min (one reused Postgres
   container per JVM via Testcontainers' singleton pattern or `@ServiceConnection` with reuse); frontend
   unit/component < 60 s; PR E2E < 8 min.
9. **Flaky tests are bugs** ([§9.3](#93-flaky-test-policy)).

---

## 1. Test strategy overview

### 1.1 Test pyramid

```
                    ┌───────────────────────────────┐
                    │ Manual / exploratory           │ per milestone (§8)
                    ├───────────────────────────────┤
                    │ Cloud verification             │ smoke on staging, ZAP, alarms, restore drill
                    ├───────────────────────────────┤
                    │ E2E (Playwright)               │ user journeys on Compose / kind / staging
                  ┌─┴───────────────────────────────┴─┐
                  │ Integration (Spring + Testcontainers)│ API ↔ DB ↔ security, contract validation
                ┌─┴────────────────────────────────────┴─┐
                │ Component (Vitest + RTL + MSW)            │ screens/forms with typed API mocks
              ┌─┴──────────────────────────────────────────┴─┐
              │ Unit (JUnit + jqwik / Vitest)                   │ money, domain rules, CSV, parsers, utils
              └────────────────────────────────────────────────┘
  Cross-cutting: architecture tests (Modulith/ArchUnit), contract checks, IaC tests,
  security scans, performance (Gatling), mutation testing (PIT, nightly)
```

### 1.2 Test levels

| Level | Tool | Runs in | Scope |
|---|---|---|---|
| L1 Unit (backend) | JUnit 6, AssertJ, jqwik, Mockito (sparingly) | `gradlew test` | `shared` primitives, services with fakes, CSV parser/writer, validators |
| L2 Architecture | Spring Modulith `ApplicationModules.verify()`, ArchUnit | `gradlew test` | module boundaries, layering, injection style, tenancy access |
| L3 Slice | `@WebMvcTest` + `MockMvcTester`, `@DataJpaTest` (Testcontainers) | `integrationTest` | controller mapping/validation/problem details; repository queries |
| L4 Integration | `@SpringBootTest(webEnvironment = RANDOM_PORT)` + `RestTestClient`, Testcontainers Postgres (+ Keycloak where auth flow matters), contract validator | `integrationTest` | full HTTP → DB with real security, RLS, sessions |
| L5 Frontend unit/component | Vitest, Testing Library, user-event, MSW (handlers typed from the OpenAPI types) | `pnpm --filter frontend test` | lib utils, hooks, forms, screens |
| L6 E2E | Playwright (+ axe) | `pnpm test:e2e` | journeys against the Compose stack (local + CI), kind (Phase 7), staging smoke (Phase 6) |
| L7 Performance | Gatling (Java DSL) | `load-tests` | N8 targets; nightly short run; before milestones full run |
| L8 Security | ZAP baseline + API scan, SEC tests (§6), scanners in CI | CI | OWASP ASVS L2 / API Top 10 checks |
| L9 Infrastructure | `terraform validate`, `tflint`, `trivy config`, `terraform test` (mock providers), `helm lint`, `helm-unittest`, `kubeconform` | CI | IaC correctness and misconfiguration |
| L10 Mutation | PIT on `shared`, `transfer`, domain services | nightly | test-suite strength (score ≥ 75%) |

---

## 2. Conventions

### 2.1 File locations and naming

| What | Where | Name |
|---|---|---|
| Backend unit | `backend/src/test/java/...` (same package as the class) | `XxxTest` |
| Backend integration | `backend/src/integrationTest/java/...` | `XxxIT` |
| Shared test fixtures | `backend/src/testFixtures/java/...` (Gradle `java-test-fixtures`) | builders `aTransaction()`, `aCategory()`, `TestUsers` |
| Frontend tests | next to the file | `*.test.ts(x)` |
| MSW handlers | `frontend/src/test/msw/` | typed with `paths` from `schema.d.ts` |
| E2E | `e2e/specs/*.spec.ts`, page objects in `e2e/pages/` | tags `@smoke`, `@a11y`, `@security`, `@perf` |
| Test data | `test-data/csv/`, `test-data/export/` (golden export files) | |
| Load tests | `load-tests/src/gatling/java/...` | `XxxSimulation` |
| HTTP examples | `backend/http/*.http` | not tests; kept working by a CI check that runs them with the IntelliJ HTTP client CLI (optional) |

### 2.2 Writing style

- One behaviour per test; Given/When/Then structure; `@DisplayName` in plain English.
- Builders with sensible defaults; tests set only what matters.
- Assert on problem `code` and status, never on message text (messages may change/translate).
- Parameterized tests (`@ParameterizedTest`, `@CsvSource`/`@MethodSource`) for rule tables
  (filters × sorts, CSV fixtures, BOLA matrix).

### 2.3 Locators (component and E2E)

Prefer `getByRole` with accessible names, then `getByLabel`, then `getByText`; `data-testid` only where no
accessible locator exists. Never CSS/XPath chains.

### 2.4 Test users and data

- Two Keycloak dev users `alice` and `bob` (realm export, **dev-only**). E2E and integration tests that
  check isolation always use both.
- Integration tests create users directly through the `account` module's test fixture (not through SQL
  that bypasses RLS), and authenticate requests with Spring Security test support (`oidcLogin()` or a
  real session obtained by the Keycloak flow test helper).
- Each integration test works on fresh users (UUID-suffixed subjects), so tests don't depend on order and
  can share one database.

---

## 3. Tooling and configuration

### 3.1 Backend

- Gradle JVM Test Suites: `test` and `integrationTest`; `check` runs both, JaCoCo merges both reports and
  enforces BUILD_PLAN §5 thresholds (generated code excluded).
- Testcontainers: `postgres:18` (digest pinned in one constant), init script creating `budget_owner` and
  `budget_app` **exactly like Compose**; Flyway runs as owner in a test `@BeforeAll`/context initializer;
  the application datasource uses `budget_app`. Keycloak container imports the same realm file as
  Compose.
- **Contract validation:** a `RestTestClient`/MockMvc filter validates every request and response of
  integration tests against `api/openapi.yaml`; an undocumented status code, header or property fails the
  test.
- Hibernate statistics enabled in the test profile; helper `assertQueryCount(n)` for list endpoints.
- PIT configured on `shared`, `transfer`, `transaction`, `category` service packages; nightly.

### 3.2 Frontend and E2E

- Vitest projects: `frontend-unit` (jsdom), `tooling` (Node: ESLint rule self-tests) and, if needed, browser
  mode for chart rendering.
- MSW: `onUnhandledFrame: 'error'` (MSW 3 name; MSW 2 called it `onUnhandledRequest`); handlers built from typed
  fixtures.
- Playwright projects: `chromium` (PR), `firefox`, `webkit`, `mobile-chrome` (nightly). Base URL
  `https://localhost:8443` (Compose), `ignoreHTTPSErrors` only for Caddy's local CA.
- Global E2E fixtures (auto): fail the test on console errors, CSP violations (`securitypolicyviolation`
  listener), requests to any origin other than the app and the IdP, and on `localStorage` keys other than
  the allow-listed UI prefs.
- Login helper signs in through the real Keycloak form once per worker and reuses the storage state per
  user.

### 3.3 Scripts (root `package.json`)

| Script | Runs |
|---|---|
| `pnpm check` | everything in BUILD_PLAN §0 rule 4 |
| `pnpm test:backend` | `gradlew test integrationTest` |
| `pnpm test:frontend` | Vitest |
| `pnpm stack:up` / `stack:down` | Compose stack |
| `pnpm stack:resilience` | Stops the app under load, then PostgreSQL, in the running stack |
| `pnpm test:e2e` | Playwright `chromium` against the running stack (`@smoke` + all) |
| `pnpm test:e2e:all` | all browsers |
| `pnpm test:a11y` / `test:security` | Playwright grep `@a11y` / `@security` |
| `pnpm test:load` | Gatling quick profile against the stack |
| `pnpm test:zap` | ZAP baseline + API scan (Docker) against the stack |

---

## 4. What to test, per area

### 4.1 `shared` (money, ids, problems)
- `MoneyParser`: valid inputs per currency exponent (JPY 0, EUR 2, KWD 3); rejects negative, zero, too many
  decimals, exponent notation, grouping separators, whitespace-only, > 10^13, NaN-like strings; `.` vs `,`
  styles. **jqwik:** `format(parse(x)) == canonical(x)` and `parse(format(n)) == n` for all valid `n`.
- Totals: sums beyond 2^53 serialize exactly as strings (test with 1,000 × 10^13), and so do sums beyond
  `Long.MAX_VALUE`, which the limits allow (1,000,000 × 10^13, ADR 0013).
- `DateRange`: inclusive, reversed range rejected, > 10 years rejected.
- Problem details: each exception type → status, `type`, `code`, `requestId`; never contains stack trace,
  exception class names or SQL (assert on the raw body).

### 4.2 Persistence and tenancy
- Migrations: apply on an empty DB; re-run is a no-op; checksum validation on.
- RLS (SEC-A12): `budget_app` without `app.user_id` sees 0 rows in every user-owned table; with user A,
  sees only A's rows; `INSERT`/`UPDATE` with another `user_id` fails `WITH CHECK`; owner-only DDL; the
  setting does not leak to the next transaction on a pooled connection.
- Constraints: amount bounds, currency pattern, color pattern, composite FK (kind and user), unique
  category name per kind case-insensitive ignoring deleted rows.

### 4.3 Module services and API (integration)
For each endpoint in [docs/architecture.md §4.3](docs/architecture.md#43-endpoints): happy path; every
validation rule (400 with `errors[]` pointing at the field); not found (404); conflict codes (409); ETag on
GET, `If-Match` missing → 428, stale → 412; idempotency behaviour where supported; pagination and sort
correctness; the user-isolation row in the BOLA matrix (§6.1 SEC-A01). Specific:
- **Categories:** in-use delete → 409 `category-in-use`; reassign to other kind → 422; reorder with
  missing/foreign ids → 422.
- **Transactions:** merge-patch semantics (absent ≠ null); kind change requires a category of the new kind
  in the same patch; restore of a non-deleted row is a no-op 200.
- **Queries:** every filter alone and combined; every sort key both directions with tie-breaker
  stability; search text with `%`, `_`, `\`, quotes, SQL fragments, emoji; page beyond the end → empty items,
  correct total.
- **Reports:** equal to an independent `BigInteger` model for random ledgers (jqwik, 200 tries);
  deleted rows excluded; per-currency separation; month buckets correct across year boundaries.

### 4.4 Authentication and sessions
- Full OIDC login against Testcontainers Keycloak: `state`, `nonce` and PKCE present on the authorization
  request (assert the redirect URL has `code_challenge_method=S256`); callback creates a session cookie
  with `__Host-` prefix, `Secure`, `HttpOnly`, `SameSite=Lax`, `Path=/`.
- Session id changes after login (fixation); logout invalidates the session (old cookie → 401) and returns
  the IdP logout URL; idle timeout (30 min) and absolute timeout (12 h) using a controllable clock.
- CSRF: state-changing request without/with wrong `X-XSRF-TOKEN` → 403 problem+json; with token → OK.
- API without session → 401 problem+json, never 302.
- First login seeds categories/settings exactly once (concurrent first requests don't double-seed).
- Rate limit: N+1th request in the window → 429 with `Retry-After`; limits per user, not global.

### 4.5 CSV and JSON transfer
- Export: BOM, CRLF, quoting of `,` `"` newlines, Unicode, formula escaping for every dangerous prefix
  (incl. after leading whitespace and a leading `'`), amounts formatted with the currency's exponent;
  streaming with bounded memory (50,000 rows; assert heap delta below a threshold or use a counting
  output stream with a small JVM in a separate test task).
- Import fixtures (copied from IWA-2 `test-data/csv/`): `valid-basic`, `valid-semicolon-decimal-comma`,
  `valid-bom-crlf`, `valid-unicode`, `mixed-invalid-rows`, `duplicates-by-id`, `duplicates-by-tuple`,
  `missing-columns`, `extra-columns`, `header-only`, `empty`, `formula-injection`, `xss-payloads`,
  `long-field`; new for Monefy (BUILD_PLAN §4.4.1, invented data only): `monefy-basic`, `monefy-mixed-invalid-rows`;
  generated at test time: `too-many-rows` (50,001), `too-large` (6 MB).
- Monefy: sign → kind and an amount without sign; `dd/MM/yyyy` (`02/10/2016` is 2 October, `10/13/2016` is a row
  error); trailing spaces in categories and notes; Latvian letters; empty note; the first `currency` is used when the
  two differ; zero amount → row error; `"2,500"` is 2500, wrong groups such as `1,00` are row errors, and with
  the delimiter `;` a comma is always a decimal one; one category name used for income and expense → two categories; a
  leading `'` is kept; blank last line; equal rows in one file are all imported; the second import finds only
  duplicates; a header that is almost Monefy's → missing-columns error.
- Duplicates: rows with ids that the user doesn't have are compared by their values, so importing a file of another
  account twice finds only duplicates.
- Property test: export → import of random ledgers reproduces the same rows (except ids).
- Commit is atomic: inject a failure on the last row (test-only DB trigger in the test schema, or a
  constraint violation crafted in data) → no categories and no rows remain.
- Account export/restore: golden file `test-data/export/v1.json` must keep restoring in future versions;
  replace and merge semantics; id remapping; cross-user ids never touch other users; truncated JSON → 400
  with zero writes; future version → 422.

### 4.6 Frontend components
- Amount input: locale parsing (`1 234,56`, `1,234.56`), currencies with 0/2/3 decimals, rejects
  negatives, converts to `amountMinor` via `bigint` (no float math — a lint rule bans `parseFloat` and
  `Number(` in `src/lib/money*`).
- API error mapping: `errors[]` → field messages; known `code`s → translated text; unknown → generic.
- Guards: 401 → sign-in screen; session-expiry warning timing with fake timers.
- Forms: keyboard-only completion, labels, error messages reserve their line (IWA-2 lesson).
- Charts: accessible table alternative renders the same numbers.

---

## 5. E2E test suite

### 5.1 Journeys (all `@smoke` run on every PR against Compose; staging runs the subset marked ☁)

| ID | Journey |
|---|---|
| J1 ☁ | Sign in (Keycloak/Cognito form) → dashboard shows defaults → sign out → `/signed-out`; back button does not show data |
| J2 ☁ | Add an income → appears in the list and dashboard totals |
| J3 | Add an expense in another currency → dashboard shows separate currency totals |
| J4 ☁ | Edit a transaction → delete → Undo restores it |
| J5 | List: each sort direction, each filter type, pagination, filters survive reload (except the search text) |
| J6 | Category: create, edit, delete blocked → reassign → delete succeeds |
| J7 | Session expiry: server session removed (admin API or short-timeout profile) → next action shows sign-in screen with the "session ended" message; after sign-in the app continues |
| J8 | Isolation: alice and bob in two browser contexts never see each other's data; bob opening alice's transaction URL gets "not found" |
| J9 | Concurrent edit: two tabs edit the same transaction → the second save shows the "changed elsewhere" message (412) |
| J10 | CSV import of a valid file: preview → commit → rows in list |
| J11 | CSV import with errors and duplicates: error list and error CSV download; skip duplicates; create missing categories |
| J12 | Account export → restore (merge and replace) |
| J13 | CSV export of the filtered view matches the visible rows |
| J14 | Delete account → signed out; signing in again gives a fresh account with default categories |
| J15 | Offline: network off → offline screen (no stale data); online → works |
| J16 | Monefy import: the preview names the format and says that accounts are not imported → commit with missing categories created → expenses and incomes in the list with the right dates |

### 5.2 Accessibility (`@a11y`)
axe (`wcag2a`, `wcag2aa`, `wcag21aa`, `wcag22aa`) on every screen in light and dark themes; no serious or
critical violations. Keyboard-only run of J2 and J10.

### 5.3 Performance (`@perf` and Gatling)
- Gatling simulations (BUILD_PLAN Step 4.3) with assertions: list p95 < 300 ms, dashboard p95 < 500 ms,
  error rate < 0.1%; import of 10,000 rows < 10 s.
- Playwright `@perf`: first list page visible < 1 s after navigation with 10,000 rows (Compose, warm).
- Nightly: 5-minute Gatling run against Compose; results trended as CI artifacts.

---

## 6. Security test plan

### 6.1 API (OWASP API Security Top 10 2023 / ASVS 5.0 L2)

| ID | Test |
|---|---|
| SEC-A01 | **BOLA matrix:** for every endpoint with an id (path or body), user B using user A's ids gets 404 and A's data is unchanged. Generated from the OpenAPI spec so a new endpoint without a matrix entry fails the test. |
| SEC-A02 | Session fixation: session id rotates on login. |
| SEC-A03 | CSRF: every state-changing operation rejects missing/wrong token (generated from the spec). |
| SEC-A04 | Unauthenticated access: every non-public operation → 401 problem+json (generated from the spec). |
| SEC-A05 | Session timeouts (idle, absolute) and logout invalidation. |
| SEC-A06 | Rate limits → 429 + `Retry-After`; per-user isolation of buckets. |
| SEC-A07 | Mass assignment: bodies with `id`, `userId`, `version`, `createdAt`, unknown keys → 400, nothing changed. |
| SEC-A08 | Resource limits: body > limit → 413; page size > 500 → 400; CSV/JSON row and field limits; query timeout produces 503 problem without details. |
| SEC-A09 | Log redaction: run a request carrying note, amount, cookies, `Authorization`; captured log output contains none of them. |
| SEC-A10 | Error leakage: malformed JSON, type mismatches, DB constraint violations, unexpected exceptions → generic problem bodies (no class names, SQL, stack traces). |
| SEC-A11 | Response headers on API responses (`Cache-Control: no-store`, `nosniff`, explicit content types). |
| SEC-A12 | RLS defence in depth (§4.2). |
| SEC-A13 | OIDC: authorization request has PKCE S256, `state`, `nonce`; a callback with a wrong `state` fails; an ID token with wrong `aud`/`iss`/expired is rejected (Keycloak with a misconfigured client, or Spring's decoder unit-tested with crafted tokens). |
| SEC-A14 | Idempotency: same key, different body → 422; keys are per user (bob can't replay alice's key). |
| SEC-A15 | Uploads: CSV with a wrong declared content type but CSV content works; binary/zip/HTML content → 415/422; filenames never reflected unescaped. |

### 6.2 Web client (OWASP Top 10 2025 / ASVS)

| ID | Test |
|---|---|
| SEC-W01 | Stored XSS: notes and category names with script/HTML payloads (`test-data/csv/xss-payloads.csv`) render as text everywhere (list, dashboard, import preview, toasts). |
| SEC-W02 | CSP: no violations during the E2E suite; the response CSP equals BUILD_PLAN §6.3 exactly. |
| SEC-W03 | No data in `localStorage`/`sessionStorage`/IndexedDB/Cache Storage except allow-listed UI prefs and the SW precache of static assets. |
| SEC-W04 | The search term never appears in URLs, history, Caddy access logs or CloudFront logs. |
| SEC-W05 | No requests to third-party origins (only the app origin and the IdP during sign-in). |
| SEC-W06 | Security headers on the HTML document (HSTS on HTTPS, COOP, CORP, Referrer-Policy, Permissions-Policy, `frame-ancestors 'none'`). |
| SEC-W07 | Cookies: `__Host-SESSION` flags; `XSRF-TOKEN` has `Secure` and `SameSite`; no other cookies. |
| SEC-W08 | Clickjacking: the app cannot be framed (test page with an iframe). |
| SEC-W10 | CSV export opened as text shows escaped formula cells. |
| SEC-W11 | Import of malicious CSV files (formula, XSS, oversized, many columns, invalid UTF-8) is handled safely. |
| SEC-W12 | After sign-out, back/forward and a reload show no user data (no-store on API, no cached HTML with data). |

### 6.3 Cloud (Phases 5–6)

| ID | Test |
|---|---|
| SEC-C01 | The ALB has no public DNS resolution to public IPs and is unreachable from the internet (scripted check). |
| SEC-C02 | RDS `PubliclyAccessible=false`; connection from outside the VPC fails; `rds.force_ssl=1`. |
| SEC-C03 | S3 buckets: public access block on; direct S3 URL for the SPA → 403; only CloudFront OAC can read. |
| SEC-C04 | No static AWS credentials: IAM credential report shows no access keys for humans; gitleaks clean; ECS task/Pod definitions contain no secrets in plain env vars. |
| SEC-C05 | GitHub OIDC: deploy role cannot be assumed from a PR or another branch (documented negative test). |
| SEC-C06 | TLS: CloudFront security policy TLSv1.2_2021+; HTTP redirects to HTTPS; `testssl.sh` summary attached. |
| SEC-C07 | Security headers and CSP served by CloudFront equal BUILD_PLAN §6.3. |
| SEC-C08 | WAF: a request matching a managed rule (e.g. a known bad input) is blocked; the rate rule triggers in a controlled test. |
| SEC-C09 | `trivy config` / `tflint` clean (or justified inline) on every infra PR. |
| SEC-C10 | ECR scan of the deployed digest: no critical findings; the deployed image digest equals the CI-built one. |
| SEC-C11 | IAM Access Analyzer: no external access findings; unused permissions reviewed before M4. |
| SEC-C12 | CloudTrail enabled with log file validation; log groups have retention; KMS keys have rotation on. |
| SEC-C13 | ZAP baseline against staging: no high alerts. |

### 6.4 Kubernetes (Phase 7)

| ID | Test |
|---|---|
| SEC-K01 | Pods run as non-root, read-only root FS, no privilege escalation, all capabilities dropped (`kubeconform` + a policy check such as `kube-linter` or Kyverno CLI in CI). |
| SEC-K02 | NetworkPolicy: from a debug pod in another namespace the app and Postgres are unreachable; the app can reach only what the policy allows. |
| SEC-K03 | No static AWS credentials in the cluster; the app's AWS calls use Pod Identity (verified via CloudTrail `AssumeRoleForPodIdentity`). |
| SEC-K04 | RBAC: the app's service account has no Kubernetes API permissions; Argo CD project restricted to this repo and namespace. |
| SEC-K05 | EKS API endpoint access restricted (CIDR or private); access entries list only expected principals. |

---

## 7. CI/CD pipelines

### 7.1 Pull request (`ci.yml`, must pass to merge)
1. Backend: `gradlew check` (unit, integration with Testcontainers, architecture, coverage, Error Prone,
   Spotless, SpotBugs).
2. API: Redocly lint; codegen drift.
3. Frontend: lint, typecheck, test with coverage, build, size budget.
4. Image build (multi-arch on `main` only; amd64 on PRs) + Trivy image scan.
5. `stack-e2e`: Compose up → smoke → resilience (graceful shutdown, database outage) → Playwright `chromium` (all `@smoke`, `@security`, `@a11y`) → ZAP baseline →
   upload reports.
6. Security: gitleaks, OSV-Scanner, Semgrep, CodeQL (separate workflow).
7. Infra (paths `infra/**`): fmt, validate, tflint, `trivy config`, `terraform test`, plan (staging) as a PR
   comment; Helm lint/unittest/kubeconform (Phase 7).

### 7.2 Nightly (`nightly.yml`, `main`)
All browsers E2E; Gatling 5-minute run; PIT mutation testing; ZAP API scan (authenticated); full OSV
re-scan; `terraform plan` drift detection for staging (non-empty plan → issue).

### 7.3 Deploy (`deploy-staging.yml`, `deploy-prod.yml`)
Build/push image → migrate task → deploy → SPA upload + invalidation → staging smoke (J1, J2, J4 ☁ +
SEC-C07 headers) → on failure, roll back (previous digest) and fail the workflow. Prod: same with manual
approval; smoke is read-only (sign in, view dashboard) with a dedicated prod test user.

### 7.4 Release (`release.yml`, tags `v*`)
SBOMs (CycloneDX for Gradle and npm, image SBOM from Trivy/Syft), changelog from Conventional Commits,
GitHub release with artifacts.

### 7.5 Build integrity checks
- The production SPA bundle contains no E2E hooks or MSW code (string markers).
- The image contains no `.env`, test resources, Gradle caches or source code beyond the jar layers.
- The deployed task definition / Helm values reference an image **digest**, not a mutable tag.

---

## 8. Manual test checklists (per milestone)

### 8.1 M0/M1/M2 — local
- Keyboard-only and screen reader (NVDA on Windows) pass through J2, J5, J10.
- Real phone: the PWA installs from the Compose stack over the LAN (Caddy certificate trusted) and is usable.
- Exploratory: 30 minutes trying to break validation, imports and concurrent edits; findings filed.

### 8.2 M3 — production readiness
- Read the Grafana dashboard during a Gatling run and explain each panel (learning journal).
- Stop Postgres during load; observe readiness, errors, recovery.

### 8.3 M4 — AWS staging
- Sign in with Cognito (incl. MFA if enabled), forgotten password flow.
- ECS Exec into a task; `psql` with an IAM token; confirm RLS as `budget_app`.
- Alarm test, restore drill (BUILD_PLAN 6.7), pause/resume per runbook, cost review in Cost Explorer.

### 8.4 M5 — Kubernetes
- Argo CD drift revert, rolling update under load, node drain, HPA scale-out; destroy and verify cost stop.

---

## 9. Quality gates and policies

### 9.1 Definition of Done — testing part (adds to BUILD_PLAN §5)
- [ ] Tests from §10 for the step exist and pass locally and in CI.
- [ ] Coverage thresholds hold; no test is skipped/disabled without a linked open question.
- [ ] New endpoints appear in the generated SEC-A01/A03/A04 matrices automatically (no manual exemption
      list growth without justification).
- [ ] Contract validation is active for all new integration tests.

### 9.2 Severity and release blocking
| Severity | Examples | Policy |
|---|---|---|
| Blocker | data of one user visible to another; auth bypass; data loss; secret leak | stop the step, fix before anything else |
| Critical | money calculation error; import partially commits; XSS; missing CSRF | must be fixed before the milestone tag |
| Major | wrong error code, a11y serious violation, perf target missed by > 50% | fix within the phase |
| Minor | cosmetic | backlog (open questions) |

### 9.3 Flaky test policy
A flaky test is quarantined only with an open question entry that names the cause hypothesis; it must be
fixed within two steps. Never "fix" flakiness with sleeps or retries in the test body (Playwright retries
in CI = 1 at most, and a retry pass is reported).

### 9.4 Test maintenance
Golden files (export v1) are never edited, only added. When the API changes in a breaking way, bump the
API version (`/api/v2`) or keep backward compatibility — the contract tests decide.

---

## 10. Tests required per build step

| BUILD_PLAN step | Required tests |
|---|---|
| 0.1 | none (tooling versions recorded) |
| 0.2 | Modulith verify test; one unit test; Error Prone/NullAway deliberate-violation check; actuator liveness test |
| 0.3 | ESLint rule self-tests (one fixture per banned pattern); one component test; MSW unhandled-request failure test |
| 0.4 | Contract validation test for `/api/v1/info`; codegen drift check; Redocly lint |
| 0.5 | Compose smoke script (headers present, non-root, health); `trivy image` |
| 0.6 | CI runs §7.1 (or noted "no remote") |
| 1.1 | §4.1 complete incl. jqwik properties; problem-details tests (SEC-A10 partial) |
| 1.2 | §4.2 complete; SEC-A12 |
| 1.3 | §4.4 complete; SEC-A02, A03, A04, A05, A06, A13 |
| 1.4 | §4.3 categories; SEC-A01/A07 rows for category endpoints |
| 1.5 | §4.3 transactions; SEC-A01/A07/A14 rows |
| 1.6 | §4.3 queries; query-count assertions; SEC-A08 (page size) |
| 1.7 | §4.3 reports incl. property tests |
| 2.1 | §4.6 guards/errors; E2E J1, J7, J14; global E2E fixtures (SEC-W02, W03, W05, W07); axe |
| 2.2 | component tests; E2E J6 |
| 2.3 | §4.6 amount/forms; E2E J2, J3, J4, J9; SEC-W01 |
| 2.4 | E2E J5, J8; SEC-W04 |
| 2.5 | component tests; dashboard assertions in J2/J3; axe light/dark |
| 2.6 | E2E J15; SEC-W06, W08, W12; bundle budget; build integrity §7.5 |
| 3.1 | §4.5 export; E2E J13; SEC-W10 |
| 3.2 | §4.5 import fixtures (incl. Monefy) + atomicity; E2E J10, J11, J16; SEC-W11, SEC-A15 |
| 3.3 | §4.5 export/restore + golden file; E2E J12 |
| 4.1 | SEC-A09 log redaction; trace span assertion (in-memory span exporter) |
| 4.2 | graceful shutdown under load (scripted); readiness behaviour test |
| 4.3 | Gatling simulations with assertions; query-count assertions |
| 4.4 | ZAP baseline + API scan; full SEC-A01 matrix in CI; `stack-e2e` job |
| 5.2 | `terraform test` for bootstrap modules; SEC-C05 |
| 5.3 | `terraform test` network module; SEC-C09, C11, C12 |
| 6.1 | SEC-C10; build integrity (digest) |
| 6.2 | SEC-C02; IAM-auth connection test (manual + documented); RLS as `budget_app` on RDS |
| 6.3 | J1 ☁ with Cognito (in 6.5/6.6) |
| 6.4 | task replacement and circuit breaker test (documented) |
| 6.5 | SEC-C01, C03, C06, C07, C08; ZAP baseline against staging (SEC-C13) |
| 6.6 | staging smoke ☁ in the pipeline; rollback test |
| 6.7 | alarm test; restore drill; manual 8.3 |
| 7.1 | helm lint/unittest/kubeconform; SEC-K01, K02 on kind; E2E smoke on kind; rolling update under load |
| 7.2 | drift revert test (documented) |
| 7.3 | SEC-K03, K04, K05; E2E smoke ☁ via CloudFront → EKS |
| 7.4 | HPA and drain tests (documented); manual 8.4 |
| 7.5 | cost-stop verification recorded |
