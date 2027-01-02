# Learning journal

> Written by the agent at the end of every BUILD_PLAN step (newest at the bottom). Short and concrete:
> it should let the owner re-learn the step in five minutes. Copy the template below for each entry.

<!--
## Step N.M — Title (YYYY-MM-DD)

**What was built:** one or two sentences.

**Concepts used**
- Concept — one-line explanation in plain words, and where it lives in the code (`path/File.java`).

**Decisions and trade-offs**
- What was chosen over what, and why (link the ADR if there is one).

**Gotchas hit**
- What went wrong or surprised, and how it was solved.

**Official docs**
- [Title](https://…)

**Explore further**
- One question or small exercise for the owner (e.g. "What happens to in-flight requests if you lower
  the graceful shutdown timeout to 1 s? Try it with the Gatling run.").
-->

## Step 0.1 — Repository bootstrap (2026-12-17)

**What was built:** the Git repository with root tooling config (`.gitignore`, `.gitattributes`,
`.editorconfig`, version files), a pnpm workspace root, and the first ADR.

**Concepts used**
- Line-ending normalisation: `.gitattributes` `* text=auto eol=lf` makes Git store and check out LF
  everywhere; `*.bat` stays CRLF. Check what Git does with `git ls-files --eol`.
- Pinned package manager: `packageManager: "pnpm@12.29.0"` in `package.json` makes every machine and CI
  use the same pnpm (via Corepack or pnpm's own version switching).
- pnpm workspace: `pnpm-workspace.yaml` lists `frontend` and `e2e` as packages of one monorepo with one
  lockfile. The Java backend stays outside it (Gradle builds it).
- Version hint files: `.nvmrc` (Node 24) and `.java-version` / `.sdkmanrc` (Java 25) let version
  managers (nvm, jenv, SDKMAN!) pick the right runtime automatically.
- ADRs: `docs/adr/0001-record-architecture-decisions.md`.

**Decisions and trade-offs**
- `.gitignore` ignores every `.env*` except `.env.example`, all Terraform state and plans, and
  kubeconfigs from day one, so a secret can't be committed by accident in later phases.
- `engines.node` is `>=24` (not `<25`), so the newer Node releases still work; `.nvmrc` sets 24 LTS.

**Gotchas hit**
- The machine had JDK 17/21/22 but no JDK 25, and `JAVA_HOME` points at 17. The Gradle toolchain
  (Step 0.2) can find JDK 25 by itself, but `JAVA_HOME` still decides which JDK runs Gradle.

**Official docs**
- [gitattributes — end-of-line conversion](https://git-scm.com/docs/gitattributes#_end_of_line_conversion)
- [pnpm workspaces](https://pnpm.io/workspaces)
- [Node.js `packageManager` field / Corepack](https://nodejs.org/api/corepack.html)
- [EditorConfig](https://editorconfig.org/)

**Explore further**
- Make a file with CRLF line endings, `git add` it, then run `git ls-files --eol` on it. What do the
  `i/` and `w/` columns show, and why does that matter for a shell script copied into a Linux image?

## Step 0.2 — Backend skeleton (2026-12-17)

**What was built:** a Spring Boot 4.2 / Java 25 app in `backend/` that starts against a Testcontainers
Postgres, exposes health and metrics on a private port, denies everything else, and whose build checks
formatting, nullness, bug patterns, module boundaries and coverage.

**Concepts used**
- Version catalog — every version in `backend/gradle/libs.versions.toml`; the build refers to
  `libs.spring.boot.starter.webmvc`. Spring's BOM pins most versions, so the catalog stays short.
- Dependency locking + verification — `gradle.lockfile` pins every resolved version;
  `gradle/verification-metadata.xml` pins every jar's SHA-256. A changed or tampered artifact fails the
  build (supply-chain defence, OWASP A03).
- JVM Test Suite plugin — `src/test` (unit: no Spring, no Docker) and `src/integrationTest` (Spring +
  Testcontainers) with their own dependencies; `check` runs both (`build.gradle.kts`, `testing { }`).
- Error Prone + NullAway in JSpecify mode — compiler plugins. `@NullMarked` packages make every type
  non-null unless marked `@Nullable`; dereferencing a nullable is a compile error. `-Werror` makes every
  Error Prone warning fail too.
- Spring Modulith — `ModularityTest` calls `ApplicationModules.verify()`: each top-level package
  (`account`, `shared`, …) is a module, and deeper packages are private to it.
- Management port — Actuator on `8081` (`application.yaml`), never routed by any proxy; the probes
  `/actuator/health/liveness` and `/readiness` are what Docker/ECS/Kubernetes will call.
- Two security filter chains (`account/security/SecurityConfig.java`) — the first matches Actuator
  endpoints and permits them; the second matches everything else and denies it. Fail closed.
- Testcontainers `@ServiceConnection` — the container bean publishes its JDBC URL/credentials to Spring;
  `./gradlew bootTestRun` uses it to run the app with no setup but Docker.
- Spring Boot 4 modularisation — starters are finer-grained (`-webmvc`, `-flyway`, `-security-oauth2-client`)
  and test support moved into matching `-test` modules (`@AutoConfigureMetrics` lives in
  `spring-boot-micrometer-metrics-test`).

**Decisions and trade-offs**
- Gradle platforms instead of the dependency-management plugin, `bootTestRun` for local runs, and the
  temporary skeleton settings: [ADR 0002](adr/0002-backend-build-conventions.md).

**Gotchas hit**
- Denied requests returned 500: Spring Security saves a denied request in the HTTP session (to replay it
  after login), and Spring Session JDBC tried to write it to a table that doesn't exist yet. Fixed by
  making the skeleton chains stateless with no request cache.
- `/actuator/prometheus` was 403 in the test: Spring Boot switches metrics exporters off in tests, so the
  endpoint didn't exist and the request fell through to deny-all. `@AutoConfigureMetrics` opts in.
- The OpenTelemetry starter pushes OTLP metrics to `localhost:4318` every minute by default — switched
  off until a collector exists (Step 4.1).
- `getting`/`registering` Kotlin DSL delegates are deprecated since Gradle 9.6; use
  `named<T>("…")` / `register<T>("…")`.

**Official docs**
- [Spring Boot reference — Actuator endpoints and Kubernetes probes](https://docs.spring.io/spring-boot/reference/actuator/endpoints.html)
- [Spring Modulith — verifying application module structure](https://docs.spring.io/spring-modulith/reference/verification.html)
- [NullAway — JSpecify support](https://github.com/uber/NullAway/wiki/JSpecify-Support)
- [Gradle — JVM Test Suite plugin](https://docs.gradle.org/current/userguide/jvm_test_suite_plugin.html)
- [Gradle — dependency verification](https://docs.gradle.org/current/userguide/dependency_verification.html)

**Explore further**
- Create `com.astats.budget.category.internal.Foo` and use it from `account`. Run
  `./gradlew test --tests ModularityTest`. What does Modulith report, and how would you expose `Foo`
  legitimately?

## Step 0.3 — Frontend skeleton (2026-12-17)

**What was built:** a React 19 + TypeScript + Vite 8 SPA in `frontend/` with Tailwind 4 and the
shadcn/ui setup, i18n, a theme switcher, strict ESLint security rules that test themselves, and Vitest
with MSW. `pnpm dev` serves it on :5173 and proxies backend paths to Spring on :8080.

**Concepts used**
- Same-origin dev proxy (AD14) — `vite.config.ts` forwards `/api`, `/oauth2`, `/login`, `/logout` to
  :8080. The browser only sees :5173, so the session cookie later stays first-party and CORS stays off.
  Caddy (Step 0.5) and CloudFront (Phase 6) take over the same role.
- Strict TypeScript — `noUncheckedIndexedAccess` makes `arr[i]` possibly `undefined`;
  `exactOptionalPropertyTypes` distinguishes "missing" from "present but undefined".
- Type-aware linting — `typescript-eslint` strict-type-checked reads the TypeScript types, so it can
  report e.g. a condition that is always false (it found one in a test).
- ESLint as a security control — `no-restricted-properties/globals/syntax` ban XSS sinks (`innerHTML`,
  `dangerouslySetInnerHTML`), code injection (`eval`, `Function`), Web Storage (except
  `src/lib/ui-prefs.ts`), and raw `fetch` outside `src/api` (architecture boundary, §3).
- Lint self-tests — `tooling/lint-rules.test.ts` lints deliberate violations in `tooling/lint-fixtures/`
  as if they lived at a given path and asserts the expected rule fires.
- MSW — intercepts `fetch` in tests; `onUnhandledFrame: 'error'` fails any request without a handler.
  `src/testing/msw/msw.test.ts` proves both directions.
- Console guard — `src/testing/console.ts`: an unexpected `console.error`/`warn` fails the test, so
  React warnings can't pile up unnoticed.
- Theme without inline styles — `applyTheme` toggles a `dark` class on `<html>`; Tailwind's
  `dark:` variant and CSS variables do the rest, which keeps `style-src 'self'` possible.

**Decisions and trade-offs**
- TypeScript 6.0 and ESLint 9 instead of the newest majors: [ADR 0003](adr/0003-frontend-toolchain-version-holds.md).
- Vitest runs two projects: `frontend-unit` (jsdom + app setup) and `tooling` (plain Node).
- The IWA-2 Button was not ported yet: it needs Radix `Slot`, and nothing uses it before Step 2.1.

**Gotchas hit**
- MSW 3 renamed `onUnhandledRequest` to `onUnhandledFrame` (it also covers WebSocket frames).
- The lint self-test ran under jsdom's setup file and crashed on `document`; it now has its own Node
  project.
- pnpm wasn't on this shell's PATH after the environment refresh: it lives in `%APPDATA%\npm`.

**Official docs**
- [Vite — server.proxy](https://vite.dev/config/server-options.html#server-proxy)
- [typescript-eslint — linting with type information](https://typescript-eslint.io/getting-started/typed-linting)
- [MSW — Node integration](https://mswjs.io/docs/integrations/node)
- [Vitest — test projects](https://vitest.dev/guide/projects)
- [Tailwind CSS v4 — dark mode](https://tailwindcss.com/docs/dark-mode)

**Explore further**
- Remove `'no-restricted-globals'` from the base rules in `frontend/eslint.config.js` and run
  `pnpm --filter frontend test`. Which self-tests fail, and which still pass because another rule also
  catches the pattern?

## Step 0.4 — API contract and code generation (2026-12-18)

**What was built:** `api/openapi.yaml` (OpenAPI 3.1) with the shared schemas and `GET /api/v1/info`;
Redocly lint with project rules; Java interfaces + DTOs and TypeScript types generated from it at
build time; `InfoController`; a typed `openapi-fetch` client; a contract validation test; and the
root `pnpm check` with a codegen drift check.

**Concepts used**
- Contract first — the YAML is written first; `openApiGenerate` (Gradle) and `pnpm codegen` derive
  code from it; the compilers prove the implementation matches. Renaming `buildVersion` in the spec
  breaks `javac` (`InfoController`) and `tsc` (the typed MSW fixture) at once.
- OpenAPI 3.1 = full JSON Schema 2020-12 (`examples` arrays, `type: [string, 'null']`).
- Security schemes — `session` (cookie) is the global default; a public operation says
  `security: []`; unsafe operations will list `session` and `csrf` together.
- RFC 9457 problem details — one error shape (`Problem`) with a stable `code` the frontend turns into
  a typed `ApiError` (`frontend/src/api/errors.ts`).
- openapi-fetch middleware — `frontend/src/api/client.ts`: adds `X-XSRF-TOKEN` from the `XSRF-TOKEN`
  cookie on unsafe methods (Spring's SPA CSRF pattern), throws `ApiError` for non-2xx, starts sign-in
  on 401.
- Contract validation — `ContractValidator` replays the real HTTP exchange against the spec; two
  negative tests (an extra property, an undocumented 500) prove it is not a no-op.
- Drift check — `scripts/codegen-drift.mjs` regenerates everything and fails if git sees a change.

**Decisions and trade-offs**
- Generated code in `com.astats.api`, `useJspecify`, fluent setters, `remoteInputSpec`, the renamed
  Atlassian validator: [ADR 0004](adr/0004-contract-tooling.md).
- `apiVersion` is read from the contract's `info.version` by the Gradle build into `build-info` — one
  source of truth.

**Gotchas hit**
- The generator's default `@Nullable` (Spring's own) is deprecated in Spring 7 → `-Werror` failed;
  the undocumented `useJspecify` option fixed it.
- Paths with a space ("AI projekts") break the generator's spec parsing → a `file:` URI.
- Windows here sets `NoDefaultCurrentDirectoryInExePath=1`, so `cmd` won't run `gradlew.bat` from the
  current folder: the Node scripts use the absolute, quoted path.
- SpotBugs `CT_CONSTRUCTOR_THROW`: a constructor that can throw. The controller can't be `final`
  (the generated interface's `@Validated` makes Spring subclass it), so the checks moved out of the
  constructor.
- MSW handlers typed with `satisfies` turn contract changes into test compile errors.
- A Step 0.2 bug surfaced only with a POST: Spring Security kept the CSRF token in the HTTP session,
  so Spring Session JDBC tried to write a table that does not exist yet (500). The SPA CSRF mode
  (`csrf.spa()`, cookie → header) needs no session and is the design §6.2 asks for anyway; a
  regression test pins it (403, no session cookie).

**Official docs**
- [OpenAPI 3.1 specification](https://spec.openapis.org/oas/v3.1.1.html)
- [RFC 9457 — Problem Details for HTTP APIs](https://www.rfc-editor.org/rfc/rfc9457)
- [Spring Security — CSRF for single-page applications](https://docs.spring.io/spring-security/reference/servlet/exploits/csrf.html#csrf-integration-javascript-spa)
- [OpenAPI Generator — spring](https://openapi-generator.tech/docs/generators/spring)
- [openapi-fetch](https://openapi-ts.dev/openapi-fetch/)

**Explore further**
- Add `format: email` to a new optional `contact` property of `Info` in the contract only. Which
  builds and tests fail, which pass, and why does the contract test still pass?

## Step 0.5 — Local stack with Docker Compose (2026-12-18)

**What was built:** the backend image (`infra/docker/Dockerfile`), the SPA/edge image
(`web.Dockerfile`), and `compose.yaml` with PostgreSQL, Keycloak (realm `budget`), a one-shot
`migrate`, the `app` and Caddy on `https://localhost:8443`; `pnpm stack:up|down|logs|smoke|scan`.

**Concepts used**
- Multi-stage builds — the JDK, Gradle and caches stay in the build stage; the runtime stage gets a
  trimmed JRE and the app. BuildKit cache mounts (`--mount=type=cache`) keep Gradle downloads between
  builds without putting them in a layer.
- Layered jars — `java -Djarmode=tools -jar app.jar extract --layers`: dependencies, loader,
  snapshot dependencies and application become separate image layers; a code change ships ~30 KB.
- `jlink` — builds a JRE that contains only the listed modules (68 MB instead of ~200 MB).
- Distroless — no shell, no package manager, nothing for an attacker to use and little for a scanner to
  flag (0 findings). RUN steps in such a stage must use the exec form.
- AOT cache (JEP 514/515) — a training run records loaded and linked classes plus method profiles;
  the next JVM maps them instead of redoing the work. Measured: 2.8 s instead of 5.0 s to ready.
- Compose startup order — `depends_on` with `service_healthy` (Postgres, Keycloak, app) and
  `service_completed_successfully` (migrate); `up --wait` blocks until everything is healthy.
- Issuer mismatch — `keycloak.localhost`: browsers send `*.localhost` to loopback; a network alias
  gives the same name to the container. One issuer string for browser and backend.
- Least privilege per container — non-root user, `cap_drop: ALL`, `no-new-privileges`,
  `read_only: true` with a `tmpfs` for `/tmp`; two database roles (owner vs app).

**Decisions and trade-offs:** [ADR 0005](adr/0005-container-image-and-local-stack.md) — distroless +
jlink, Java healthcheck class, AOT cache trained at build time, smoke test inside the network, and the
image size budget.

**Gotchas hit**
- Hibernate's `ddl-auto: validate` opens a connection even with JDBC metadata access off: the training
  run sets `ddl-auto=none`.
- The training run doubled as a test of the jlink list: Spring Data needed `java.compiler`.
- `migrate` runs without a web server, so a `@Configuration` that needs `HttpSecurity` broke it:
  `@ConditionalOnWebApplication`, plus `MigrateModeIT` (which fails without the fix).
- Gradle dependency verification passed on this machine only because the local cache already had
  parent POMs: regenerate `verification-metadata.xml` against an empty `GRADLE_USER_HOME`.
- Caddy chooses the site by `Host` header and answers unknown hosts with an empty 200.
- The Caddy binary has a file capability; with `cap_drop: ALL` it cannot start until `setcap -r`.
- Avast Web Shield intercepts HTTPS to `localhost` and replaces untrusted certificates; trust Caddy's
  root for your Windows user (README), and test from inside the network.
- Git Bash rewrites `/healthcheck` into a Windows path in `docker exec` arguments: `MSYS_NO_PATHCONV=1`.
- Trivy exits 1 both for findings and for its own errors: use a distinct `--exit-code`.

**Official docs**
- [Docker — multi-stage builds](https://docs.docker.com/build/building/multi-stage/) and
  [cache mounts](https://docs.docker.com/build/cache/optimize/#use-cache-mounts)
- [Compose — startup order](https://docs.docker.com/compose/how-tos/startup-order/)
- [Spring Boot — efficient container images](https://docs.spring.io/spring-boot/reference/packaging/container-images/efficient-images.html)
- [Keycloak — hostname](https://www.keycloak.org/server/hostname) and
  [importing realms](https://www.keycloak.org/server/importExport)
- [Caddy — reverse_proxy](https://caddyserver.com/docs/caddyfile/directives/reverse_proxy)
- [Trivy — image scanning](https://trivy.dev/latest/docs/target/container_image/)

**Explore further**
- Run `docker history budget-app:local`, change one line in `InfoController` and rebuild: which layers
  are rebuilt and pushed? Then add a dependency and compare.

## Step 0.6 — CI pipeline (2026-12-20)

**What was built:** `.github/workflows/ci.yml` (pnpm check with coverage artifacts; image build for
amd64, plus arm64 on `main`; Trivy image gate; the Compose stack with `stack:smoke`; gitleaks,
OSV-Scanner, Semgrep, Trivy fs), `codeql.yml`, and `renovate.json`.

**Concepts used**
- Workflows, jobs, steps and runners; a matrix (one image job per architecture) built from an
  expression.
- Supply-chain hardening: actions pinned by commit SHA (a tag can be moved, a SHA cannot), images by
  digest, a read-only `GITHUB_TOKEN` by default, `persist-credentials: false`, `concurrency` groups,
  and a cache only `main` may write (cache poisoning).
- Scanners and what each sees: gitleaks (secrets in history), OSV-Scanner (lockfiles vs. OSV
  database), Semgrep (pattern rules on source), CodeQL (data-flow analysis), Trivy (files and images).
- BuildKit's GitHub Actions cache (`type=gha`) and loading images into the runner's Docker.
- Renovate: digest pinning, grouping, a 7-day release-age delay, a regex manager for images in
  scripts and Java, and rules that encode ADR decisions (TypeScript 6.0, ESLint 9).

**Decisions and trade-offs:** [ADR 0006](adr/0006-ci-pipeline-and-dependency-updates.md).

**Gotchas hit**
- Antivirus TLS interception also breaks containers on this machine (Semgrep, OSV-Scanner): locally a
  CA bundle with the antivirus root is mounted; CI needs nothing.
- A static matrix `include` adds combinations instead of filtering them.
- Files created on Windows have no executable bit in git: `git update-index --chmod=+x`.
- Partial `--write-verification-metadata` runs can leave the file incomplete: regenerate against an
  empty Gradle home, with `--rerun-tasks` (an up-to-date task resolves nothing, so its tool
  dependencies such as the Spotless formatter are never recorded).
- The build environment leaks into a Dockerfile `RUN`: BuildKit sets `OTEL_*` variables for its own
  tracing, and Spring Boot read them during the AOT training run. Builds should not depend on the
  builder's environment.

**Official docs**
- [GitHub Actions — workflow syntax](https://docs.github.com/en/actions/writing-workflows/workflow-syntax-for-github-actions)
- [Security hardening for GitHub Actions](https://docs.github.com/en/actions/security-for-github-actions/security-guides/security-hardening-for-github-actions)
- [Renovate docs](https://docs.renovatebot.com/)
- [actionlint checks](https://github.com/rhysd/actionlint/blob/main/docs/checks.md)

**Explore further**
- Open a PR that adds a fake AWS key to a test file: which job fails first, and what does GitHub's own
  push protection do before CI even runs?

## Step 1.1 — Shared domain primitives (2026-12-21)

**What was built:** the `shared` kernel: `AmountMinor`, `CurrencyCode`, `MoneyParser`/`MoneyFormatter`,
`MoneyTotal`, `Kind`, `DateRange`, the `DomainException` family, `IdGenerator` (UUIDv7) and a `Clock`
bean; in `shared.web` the `RequestIdFilter` and `ProblemDetailsAdvice`; strict Jackson settings.

**Concepts used**
- RFC 9457 problem details: one JSON shape for every error. Spring's `ProblemDetail` plus
  extension properties (`code`, `requestId`, `errors`); `ResponseEntityExceptionHandler` funnels all
  of Spring MVC's exceptions through `handleExceptionInternal`, where we replace its body
  (`shared/web/ProblemDetailsAdvice.java`).
- Sealed classes plus pattern-matching `switch`: the advice maps each `DomainException` subclass to
  a status, and the compiler fails if a subclass is ever left out.
- Property-based testing with jqwik: `MoneyProperties` states "parse(format(n)) == n" and "format(parse(x))
  is canonical", generates 1,000 cases each, and shrinks a failure to the smallest example. A planted
  bug (`stripTrailingZeros`) was shrunk to `"1"` EUR → `"1"` instead of `"1.00"`.
- UUIDv7 (RFC 9562): 48-bit millisecond timestamp first, so new ids sort after old ones and B-tree
  inserts stay at the right edge of the index; the rest is random, so ids are not guessable.
- MDC (Mapped Diagnostic Context): per-thread key/values that the log pattern prints. The filter puts
  `requestId` there and removes it in `finally`.
- `BigDecimal` scale: `new BigDecimal("1.50").scale()` is 2. That is how "too many decimals" is
  checked exactly, without floating point.

**Decisions and trade-offs:** [ADR 0007](adr/0007-shared-kernel-and-problem-details.md), mainly codes
from an explicit status table (not reason phrases), no `detail`, and the request id always generated.

**Gotchas hit**
- FindSecBugs flagged the decimal and kebab-case regexes as ReDoS candidates. They were linear, but a
  plain character scan was just as short, so the regexes went.
- HTTP 413's reason phrase is "Content Too Large" (RFC 9110), so codes derived from phrases would
  have drifted. That was the reason for the status table.
- `@CsvSource` with values like `12,34` needs another delimiter (`|`).
- jqwik's `filter` on a rare condition (multiples of 1000) would exhaust its tries; generate the
  values you want directly (`k * unit`).
- A new test dependency needs both `dependencies --write-locks` and
  `--write-verification-metadata sha256`; writing locks during a failing build saves nothing.

**Official docs**
- [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457)
- [Spring — Error responses](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-ann-rest-exceptions.html)
- [jqwik user guide](https://jqwik.net/docs/current/user-guide.html)
- [RFC 9562 — UUIDv7](https://www.rfc-editor.org/rfc/rfc9562#name-uuid-version-7)

**Explore further**
- Remove `fail-on-unknown-properties: true` from `application.yaml` and run `ProblemDetailsIT`:
  which test fails, and which attack (OWASP API3, mass assignment) does that setting stop once
  real DTOs exist?

## Step 1.2 — Database schema, Flyway and tenancy (2026-12-23)

**What was built:** five Flyway migrations (users, categories, transactions, imports, audit log, Spring
Session, row-level security), the tenancy code in `shared.tenancy`, and entities with repositories for
users, settings, categories and transactions.

**Concepts used**
- Row-level security (RLS): Postgres adds a policy to every query on a table (`V5__rls.sql`). `USING`
  decides which rows you see, `WITH CHECK` which rows you may write.
- `ENABLE` against `FORCE`: `ENABLE` exempts the table owner, `FORCE` doesn't. Superusers and
  `BYPASSRLS` roles always skip it, so the app must be neither.
- Two roles: `budget_owner` changes the schema, `budget_app` only reads and writes data.
- `set_config(name, value, true)`: a setting that ends with the transaction, which makes it safe on
  pooled connections. Afterwards it reads as `''`, not NULL, hence the `NULLIF` in the policies.
- `@TenantId`: Hibernate fills the column on insert and adds it to every query it generates
  (`CategoryEntity`). It doesn't touch native SQL; RLS does.
- Composite foreign key `(user_id, category_id, kind)`: the database itself rules out another
  user's category, or one of the wrong kind.
- `@Version`: `UPDATE … WHERE version = ?` detects concurrent changes. It will drive the ETags.

**Decisions and trade-offs:** [ADR 0008](adr/0008-tenancy-and-row-level-security.md): the setting is made
in the JPA dialect, so no code path can forget it.

**Gotchas hit**
- RLS can turn indexes off: `ILIKE` isn't "leakproof", so the trigram index is unusable for the app.
  Always run `EXPLAIN` as the role the application uses.
- A role can't alter another role without extra rights, so the statement timeout moved to the role script.
- A merge can turn `main` red without a code change: the scanners started reporting a critical
  Tomcat CVE only after the PR's scans had passed.
- Building the images locally failed because the antivirus intercepts TLS inside containers.
  The app image was checked with a jar built on the host; CI builds the real Dockerfile.

**Official docs**
- [Row Security Policies](https://www.postgresql.org/docs/18/ddl-rowsecurity.html)
- [CREATE POLICY](https://www.postgresql.org/docs/18/sql-createpolicy.html)
- [Flyway — Migrations](https://documentation.red-gate.com/flyway/flyway-concepts/migrations)

**Explore further**
- Connect with `psql` as `budget_app` and select from `categories`. Then try
  `BEGIN; SELECT set_config('app.user_id', '<a user id>', true);` and select again. What do you see after
  `COMMIT`, and why?

## Step 1.3 — Authentication, sessions and the account module (2026-12-23)

**What was built:** sign-in through Keycloak with a server-side session, CSRF protection, session timeouts,
logout, rate limiting, the audit log, and the endpoints for the current user, settings and account deletion.

**Concepts used**
- Backend-for-frontend (BFF): the server does the OIDC flow and the browser only gets a cookie. The
  alternative, tokens in the SPA, lets any XSS steal them (`SecurityConfig`).
- Authorization Code + PKCE: the provider returns a one-time code, which is useless without the secret
  verifier that only our server has. `state` ties the callback to this browser, `nonce` ties the ID
  token to this sign-in.
- `__Host-` cookie prefix: the browser itself refuses the cookie unless it is `Secure`, has `Path=/` and
  no `Domain`.
- Session fixation: an attacker plants a session id they know, then waits for you to sign in. Changing
  the id at sign-in defeats it.
- CSRF token for SPAs: JavaScript copies a readable cookie into a header. Another site can make the
  browser send our cookies, but can't read them, so it can't set the header.
- Idle against absolute timeout: Spring Session only knows the first. `AbsoluteTimeoutFilter` adds the
  second, so constant use can't keep a stolen session alive.
- Token bucket: a bucket refills at a steady rate and each request takes one token (`RateLimiter`).
- `ScopedValue` (Java 25): a value visible only while a block runs, and unlike a `ThreadLocal` it can't be
  left behind (`CurrentUser.callAs`).
- Modulith events: `account` publishes `UserRegistered`, `category` seeds its defaults, and `account`
  doesn't know that categories exist.

**Decisions and trade-offs:** [ADR 0009](adr/0009-sign-in-sessions-and-tokens.md), mainly that access and
refresh tokens are thrown away, because nothing needs them.

**Gotchas hit**
- Loading a session needs a transaction, our transactions ask for the current user, and the current user
  comes from the session. Spring Session therefore got its own transaction manager.
- When the provider is down, the filter that *starts* a sign-in answers 500. Its failure handler is
  separate from the one `oauth2Login` configures.
- A malformed `If-Match` gave 500 until the generated interfaces used Spring's built-in method validation.
- `gradlew check` doesn't build the boot jar. The first container test ran the previous step's jar, and
  only the smoke test's new checks showed it.

**Official docs**
- [Spring Security — OAuth 2.0 Login](https://docs.spring.io/spring-security/reference/servlet/oauth2/login/index.html)
- [Spring Session — JDBC](https://docs.spring.io/spring-session/reference/configuration/jdbc.html)
- [Spring Modulith — Events](https://docs.spring.io/spring-modulith/reference/events.html)
- [OWASP — Session Management Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Session_Management_Cheat_Sheet.html)

**Explore further**
- Sign in, then disable the user in the Keycloak admin console and reload `/api/v1/me`. Why does it still
  work, for how long, and what would back-channel logout change?

## Step 1.4 — Categories API (2026-12-23)

**What was built:** the endpoints to list, create, change, delete, restore, reorder and reassign categories, a
64 KB limit for request bodies, and a test matrix that tries every id-taking endpoint as another user.

**Concepts used**
- Dependency inversion: `category` declares the interface `CategoryUsage`, and `transaction` implements
  it. The call goes one way while the code dependency goes the other, so there is no module cycle.
- Advisory lock: a Postgres lock on a number you choose instead of on a row. It suits rules over a set of
  rows, such as "at most 200" (`CategoryRepository.lockAll`).
- Check-then-act race: two requests both see 199 categories and both insert. A check is only worth
  something if nothing can change before the commit.
- BOLA (Broken Object Level Authorization): using somebody else's id. `ObjectLevelAuthorizationIT` fails
  if the contract gains an operation with an id that the matrix doesn't cover.
- Merge patch: absent means "leave it", `null` means "remove it" (RFC 7396). Java objects show both as null.
- Soft delete with a partial unique index: `WHERE deleted_at IS NULL` frees the name of a deleted row.
- Chunked transfer: a request without `Content-Length`, so a size limit has to count bytes as they arrive.

**Decisions and trade-offs:** [ADR 0010](adr/0010-category-rules-across-modules-and-rows.md).

**Gotchas hit**
- A security matrix can pass because its requests are simply wrong. Each one is therefore also sent by the
  owner, where it must succeed.
- `uniqueItems` in the contract makes the generator use a `Set`, which drops duplicates silently. The
  order's ids stay a list, and the service rejects duplicates.
- A NUL character in a name is valid JSON, but Postgres can't store it. The contract's pattern excludes
  control characters.
- `@WebMvcTest` loads every filter but not the beans a filter needs; import those in the test.

**Official docs**
- [PostgreSQL — Advisory locks](https://www.postgresql.org/docs/18/explicit-locking.html#ADVISORY-LOCKS)
- [RFC 7396 — JSON Merge Patch](https://www.rfc-editor.org/rfc/rfc7396)
- [OWASP API1:2023 — BOLA](https://owasp.org/API-Security/editions/2023/en/0xa1-broken-object-level-authorization/)

**Explore further**
- Remove `categories.lockAll(userId)` from `CategoryService.lock()` and run `CategoryApiIT`. Which tests fail,
  with which status, and why does the duplicate name still not get into the database?

## Step 1.5 — Transactions API (2026-12-27)

**What was built:** the endpoints to create, read, change, delete and restore transactions, with safe retries
through `Idempotency-Key`.

**Concepts used**
- Idempotency key: the client names its request, and the server remembers the answer under that name. It
  works because key and transaction commit together (`IdempotencyKeys`).
- `INSERT … ON CONFLICT DO NOTHING` as a lock: Postgres can't tell whether a key conflicts until the other
  transaction ends, so it waits. No separate lock is needed.
- `lock_timeout`: limits the wait for a lock, while `statement_timeout` limits the whole statement.
  `SET LOCAL` ends with the transaction, so a pooled connection isn't affected later.
- Shared and exclusive locks: many transactions can hold the category lock in shared mode, but a category
  change needs it alone (`CategoryLookup.holdCategories`).
- `SELECT … FOR UPDATE`: two restores of the same transaction run one after the other, and the second one
  sees that there is nothing left to do (`TransactionRepository.findForRestore`).
- Jackson mixin: annotations for a class you can't edit, here a generated one (`TransactionPatchMixin`).

**Decisions and trade-offs:** [ADR 0011](adr/0011-idempotency-keys-in-the-same-transaction.md).

**Gotchas hit**
- A row lock on the category would not be enough. Deleting a category first checks whether it is in use, and
  only then waits for the row. By then the check is out of date.
- Jackson is lenient by default: it reads 12.5 as 12, and a timestamp as a date. For money that is silent
  corruption, so it is now an error (`application.yaml`).
- Spring doesn't translate the SQL state for a lock timeout (`55P03`), so the first version answered 500.
  Only a test that really held the key showed it.
- Java's `LocalDate` accepts the years -0001 and +12026, which the contract's format doesn't.

**Official docs**
- [PostgreSQL — Explicit locking](https://www.postgresql.org/docs/18/explicit-locking.html)
- [PostgreSQL — INSERT … ON CONFLICT](https://www.postgresql.org/docs/18/sql-insert.html#SQL-ON-CONFLICT)
- [RFC 7396 — JSON Merge Patch](https://www.rfc-editor.org/rfc/rfc7396)

**Explore further**
- In `psql`, start a transaction, insert a key and don't commit. Insert the same key in a second session, then
  try `COMMIT` and `ROLLBACK` in the first. What does the second session report in each case, and why?

## Step 1.6 — Transaction queries (2026-12-30)

**What was built:** `GET /transactions` with filters, literal text search in notes, eight sort orders and pages.

**Concepts used**
- Bind parameter: the value travels separately from the SQL, so it can never become SQL. Column names and
  directions can't be bound; they come from a fixed list (`TransactionSearch.orderBy`).
- Escaping for `LIKE`: binding stops SQL injection, but `%`, `_` and `\` would still be wildcards inside the
  value. That needs escaping as well (`TransactionSearch.escapeLike`).
- Tie-breaker: SQL promises no order among equal rows. A unique last sort key makes pages reliable.
- Incremental sort: the index delivers rows by date, and Postgres sorts only the few rows of the same day by
  id. With a `LIMIT` it stops after one page.
- Testing against a model: `TransactionListIT` filters and sorts the same rows in Java for all 32 filter
  combinations and 8 orders, and compares the result.

**Decisions and trade-offs:** [ADR 0012](adr/0012-transaction-list-with-jdbcclient.md).

**Gotchas hit**
- Spring converts a query parameter to an enum by its Java name (`INCOME`), not its contract value
  (`income`). The generator writes converters for that, but they must be imported
  (`EnumParameterConfiguration`).
- Java's `UUID.compareTo` treats the halves as signed numbers, so its order differs from Postgres's. The
  test compares ids as text.
- The test that checks which operations take ids looked only at paths and bodies. It now also covers query
  parameters.

**Official docs**
- [PostgreSQL — Using EXPLAIN](https://www.postgresql.org/docs/18/using-explain.html)
- [PostgreSQL — Pattern matching](https://www.postgresql.org/docs/18/functions-matching.html#FUNCTIONS-LIKE)
- [Spring — JdbcClient](https://docs.spring.io/spring-framework/reference/data-access/jdbc/core.html#jdbc-JdbcClient)

**Explore further**
- Page 1,000 has to read everything before it. How would "50 transactions older than this one"
  (keyset pagination) look in SQL, and which feature of our list would it make impossible?

## Step 1.7 — Reports API (2026-12-30)

**What was built:** totals per currency, totals by category and totals by month, plus example requests for the
whole API in `backend/http/`.

**Concepts used**
- Conditional aggregation: `sum(x) FILTER (WHERE …)` computes income and expense in one pass over the rows
  (`ReportService`).
- Property-based test against a model: jqwik invents 200 ledgers, periods, dates and time zones. The SQL must
  give the same result as adding up in Java (`ReportPropertiesIT`). When it fails, jqwik looks for a smaller
  ledger that fails too.
- Mutation check by hand: break the code on purpose and see whether a test notices. It shows what a green test
  is worth.

**Decisions and trade-offs:** [ADR 0013](adr/0013-reports-in-sql.md).

**Gotchas hit**
- The plan's own limits allow a sum that doesn't fit in a `long`. Multiply the limits before trusting "can't
  overflow".
- `date_trunc('month', date)` converts the date to a `timestamptz` in the session's time zone. That sounds like
  a bug, but removing our cast to `timestamp` broke no test: casting back to `date` uses the same zone and
  undoes it. The cast only spares us that reasoning.
- jqwik has no Spring extension here. `TestContextManager` does the injection and shares the cached context.

**Official docs**
- [PostgreSQL — Aggregate functions](https://www.postgresql.org/docs/18/functions-aggregate.html)
- [jqwik user guide](https://jqwik.net/docs/current/user-guide.html)
- [Spring — TestContext framework](https://docs.spring.io/spring-framework/reference/testing/testcontext-framework.html)

**Explore further**
- Remove `deleted_at IS NULL` from one query and run `ReportPropertiesIT`. How small is the ledger that jqwik
  reports, compared with the first one that failed?

## Step 2.1 — App shell, authentication flow and settings (2026-12-31)

**What was built:** the web app's frame: sign-in and signed-out screens, navigation, Settings, account deletion,
handling of ended sessions, and the first Playwright tests against the Compose stack.

**Concepts used**
- BFF guard: the cookie is `HttpOnly`, so the SPA asks `GET /me` who is signed in (`SessionGuard.tsx`). The guard is
  for convenience; the API protects the data.
- Server state: TanStack Query holds a cache of what the server said, not the truth. That gives "forget everything"
  a precise meaning: `queryClient.clear()` (`src/api/account.ts`).
- Optimistic locking in a UI: the form keeps only the user's changes and sends the `ETag` it displays. A 412 becomes
  "changed elsewhere" (`SettingsPage.tsx`).
- Playwright fixtures: `guard` wraps every test and fails it on CSP violations, foreign requests, unexpected
  storage or cookies (`e2e/fixtures/`).

**Decisions and trade-offs**
- The SPA computes the session's end instead of polling: [ADR 0014](adr/0014-session-state-in-the-spa.md).
- Tests that change an account create a Keycloak user through its admin API. Otherwise every local run would
  delete alice's data.
- No Radix and no form library yet: native elements and three selects don't need them.

**Gotchas hit**
- `openapi-fetch` remembers `fetch` when the client is created. Our client is created on import, before MSW replaces
  `fetch`, so the tests called the real network. It now looks `fetch` up at each call.
- Chromium logs every 4xx as a console error. The guard has to know which answers the app expects.
- `<html lang>` must name the language of the texts, not the chosen locale: with `de-DE` the numbers are German but
  the texts are still English, and a screen reader would read them with a German voice.

**Official docs**
- [TanStack Query — Important defaults](https://tanstack.com/query/latest/docs/framework/react/guides/important-defaults)
- [React Router — Routing](https://reactrouter.com/start/data/routing)
- [Playwright — Fixtures](https://playwright.dev/docs/test-fixtures)
- [MDN — If-Match](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/If-Match)

**Explore further**
- Open the app in two tabs and leave one idle for half an hour. Which tab signs out, and how could a
  `BroadcastChannel` keep them in step?

## Step 2.2 — Categories UI (2026-12-31)

**What was built:** the categories page: list by kind, create, edit, reorder, delete (moving the transactions first
if needed) and restore.

**Concepts used**
- Optimistic update: `onMutate` changes the cached list before the server answers, and `onSettled` reloads the
  truth (`useReorderCategories` in `src/api/categories.ts`).
- Mutation `scope`: mutations with the same scope run one after the other. Without it, two orders could overtake
  each other and the older one would win.
- Merge patch: `PATCH` with `application/merge-patch+json` changes only the properties it contains.
- Native modal dialog: `showModal()` traps the focus and makes the rest of the page inert (`Dialog.tsx`).
- A stateful fake: `FakeCategories` answers component tests like a small server, so a test can say "changed
  elsewhere" instead of listing responses.

**Decisions and trade-offs:** [ADR 0015](adr/0015-changing-categories-in-the-spa.md).

**Gotchas hit**
- `dialog.close()` returns the focus only while the element is still in the page. The cleanup of `useEffect` runs
  too late for that; the cleanup of `useLayoutEffect` runs in time.
- An E2E test failed only when the machine was busy: Playwright's `click()` waits until a button is enabled, but
  `press()` doesn't. `--repeat-each` finds such tests before CI does.
- Two deliberate bugs in the reordering survived the first tests, because the fake server answered faster than the
  test clicked. Tests about overlapping requests need a server that is slower than the user.

**Official docs**
- [TanStack Query — Optimistic updates](https://tanstack.com/query/latest/docs/framework/react/guides/optimistic-updates)
- [RFC 7396 — JSON Merge Patch](https://www.rfc-editor.org/rfc/rfc7396)
- [WAI-ARIA — Modal dialog pattern](https://www.w3.org/WAI/ARIA/apg/patterns/dialog-modal/)

**Explore further**
- Set the network to "Slow 3G" in the browser's developer tools and move a category up three times quickly. In
  which order do the requests run, and what happens if you go offline after the second click?

## Step 2.3 — Transactions CRUD UI (2026-12-31)

**What was built:** a form to add, edit and delete transactions, an "Undo" message, and a simple list of the latest 50.

**Concepts used**
- Idempotency key: the client names its request with a UUID, so repeating it after a lost answer returns the first
  result instead of storing a second transaction (`useCreateTransaction` in `src/api/transactions.ts`).
- Schema with a transformation: Zod checks the text of the form and returns what the API takes, so nothing is
  converted twice (`transaction-form.ts`).
- Uncontrolled inputs: React Hook Form leaves the values in the DOM and re-renders only what changed.
- Live region: `role="status"` makes screen readers announce the message (`Toast.tsx`).

**Decisions and trade-offs:** [ADR 0016](adr/0016-transaction-form.md).

**Gotchas hit**
- `Intl` and `java.util.Currency` disagree on decimals: for the forint, `Intl` says 0 and Java says 2. Rule: the side
  that stores the number decides.
- React Hook Form focuses the first *registered* field with an error, not the first on the page.
- A double click sent two requests: validation is asynchronous, so the button was disabled too late. The form now
  ignores a second submission itself.
- An error message that wrapped to two lines on a phone moved "Save" between pressing and releasing, so the click was
  lost. A long note pushed the amounts off the screen. Only looking at a phone-sized page showed both.
- Vitest can share a cache of compiled modules between runs. Our deliberate bugs seemed to go unnoticed, because later
  runs read the files of earlier ones. If a check says "all fine" where it shouldn't, suspect the check first.

**Official docs**
- [React Hook Form](https://react-hook-form.com/get-started)
- [Zod](https://zod.dev/)
- [IETF draft — The Idempotency-Key HTTP header](https://datatracker.ietf.org/doc/draft-ietf-httpapi-idempotency-key-header/)
- [MDN — Intl.NumberFormat](https://developer.mozilla.org/en-US/docs/Web/JavaScript/Reference/Global_Objects/Intl/NumberFormat)

**Explore further**
- In the developer tools, block the answer of `POST /transactions` (or go offline right after clicking "Save"), then
  save again. Compare the `Idempotency-Key` headers. What happens if you change the note in between?

## Step 2.4 — Transaction list: sorting, filtering, pagination (2026-12-31)

**What was built:** the list as a sortable table (cards on phones) with filters, search and pages; the search moved from a
`GET` to a `POST`, and Caddy got an access log.

**Concepts used**
- Search by `POST`: URLs are kept in logs and histories, bodies aren't. So the search text travels in the body
  (`searchTransactions` in `api/openapi.yaml`).
- Headless table: TanStack Table knows columns and order, we write the HTML. With `manualSorting` it doesn't sort,
  because the browser has only one page (`TransactionRows.tsx`).
- URL as state: `list-params.ts` turns the address into filters and back. It treats the address as untrusted input.
- Placeholder data: the old page stays until the new one arrives (`keepPreviousData`), and the next page is loaded ahead.
- Debouncing: a request goes out only after 300 ms without a key press (`useDebouncedValue.ts`).
- `flushSync`: React renders at once instead of when it suits. Needed where the next click builds on the result.

**Decisions and trade-offs:** [ADR 0017](adr/0017-search-transactions-with-post.md).

**Gotchas hit**
- "The log doesn't contain the text" was true from the start, because there was no log. The test now first finds a marker
  it put in a URL itself. A test for something's absence needs proof that it would see it.
- Caddy logs errors separately, with the whole request. Filtering only the access log would have leaked the sign-in's
  code whenever the app was down. The filter is now on the logger that both use.
- Playwright's `getByLabel('Note')` also finds "Search notes", so a test filled in the wrong field while the page was
  still changing. Use `exact: true` once a name is part of another one.
- Two deliberate bugs survived the first tests, because a second safeguard hid them. Test what the user sees, not only
  which requests were sent.

**Official docs**
- [TanStack Table — Sorting](https://tanstack.com/table/latest/docs/guide/sorting)
- [TanStack Query — Paginated queries](https://tanstack.com/query/latest/docs/framework/react/guides/paginated-queries)
- [Caddy — log directive](https://caddyserver.com/docs/caddyfile/directives/log)
- [MDN — aria-sort](https://developer.mozilla.org/en-US/docs/Web/Accessibility/ARIA/Reference/Attributes/aria-sort)

**Explore further**
- Pages are found by counting (`OFFSET`). Open page 1, add a transaction in another tab, then go to page 2: which
  transaction do you see twice? How would "everything after this date and id" (keyset pagination) avoid that, and what
  would the page numbers become?

## Step 2.5 — Dashboard (2026-12-31)

**What was built:** the dashboard: totals per currency for a period, expenses by category, income and expenses of the
last 12 months, and the latest five transactions.

**Concepts used**
- Code splitting: `lazy(() => import(…))` puts Recharts in its own file, which the browser loads after the page
  (`Reports.tsx`). `Suspense` shows something else until then.
- Text alternative: an SVG says nothing to a screen reader. The drawing is one `role="img"` with a summary, and a table
  has the amounts. The table also helps everyone who wants the exact numbers.
- Hierarchical cache keys: `['transactions', 'reports', …]` is outdated together with `['transactions']`
  (`src/api/reports.ts`). No list of "also refresh this" to forget.
- Placeholder data, with an exception: while a new period loads, the old totals stay. The months don't, because their
  answer doesn't say its currency, and yen would be shown as euros.
- Exact and inexact numbers: sums arrive as strings and are added as `bigint`. Only the length of a bar is a float.

**Decisions and trade-offs:** [ADR 0018](adr/0018-dashboard-charts-and-reports.md).

**Gotchas hit**
- Both the dashboard and the list have `?period=`. The editor returns to "the list with its filters", and would have
  taken the dashboard's period for one of them.
- When refreshing fails, TanStack Query keeps the old data and sets `isError`. Checking only for data would have shown
  totals from before a change as if they were current. The review found it, not the tests.
- A test failed only in CI. Tracing is off there, so Playwright types faster, and that revealed a real bug: React Hook
  Form focuses the first error again in a timer, and moved the focus away in the middle of typing. Before calling a test
  flaky, repeat it under CI's settings (`CI=true`, `--repeat-each`) and record what happens.

**Official docs**
- [React — lazy](https://react.dev/reference/react/lazy)
- [Recharts — BarChart](https://recharts.github.io/en-US/api/BarChart)
- [TanStack Query — Query keys](https://tanstack.com/query/latest/docs/framework/react/guides/query-keys)
- [W3C — Complex images](https://www.w3.org/WAI/tutorials/images/complex/)

**Explore further**
- Open the browser's network panel and reload the dashboard. When does `DashboardCharts-….js` start loading, and what
  would change if the router loaded the whole dashboard lazily instead?

## Step 2.6 — PWA shell and production build (2026-12-31)

**What was built:** the app can be installed and starts without a network, where it shows an offline screen. New
versions ask before they replace the running one, and the size of the first download has a limit.

**Concepts used**
- Service worker: a script between the page and the network, which outlives the page. On its first visit the browser
  stores the files of the build (precaching), and later answers from there (`frontend/vite.config.ts`).
- App shell: only the program is stored, not what the API answers. A stored balance could be old, or be seen by the next
  person at the computer.
- Navigation fallback: `/categories` isn't a file, so the worker answers with `index.html`. `/login/...` must not get
  that answer, or nobody could sign in. Hence the exclusion list.
- Waiting worker: a new version is installed, then waits while a tab still uses the old one. "Reload" sends it
  `SKIP_WAITING` (`PwaUpdater.tsx`).
- Route-level code splitting: `lazy` on a route loads the page's code when somebody goes there (`router.tsx`). The first
  download fell from 216 to 171 KB.
- Web app manifest: name, icons and colors for the installed app.

**Decisions and trade-offs:** [ADR 0019](adr/0019-service-worker-and-offline-screen.md).

**Gotchas hit**
- TanStack Query believes it is online until it hears otherwise. An app that started offline would never have continued
  by itself.
- At the second Escape, Chrome closes a dialog whether the page agrees or not. Ours opens again, but by then the browser
  had forgotten which field had the focus.
- A "Reload" button that waits for the new worker to control the page never reloads a page that has no worker, as after
  Ctrl+Shift+R. The review found it. Now the button watches the waiting worker itself.
- One tab that updates makes the new worker take over in all tabs. The usual recipe reloads them all, including the one with
  a half-filled form.
- pnpm stopped the installation, because a package was published with less proof of origin than the version before.
- The test against framing first passed the wrong way: Chrome blocked the frame, but not because of our header. A test
  that something is refused should also check why.
- Chrome fetches the script of a service worker with full certificate checks, even if the page was let through.

**Official docs**
- [MDN — Service Worker API](https://developer.mozilla.org/en-US/docs/Web/API/Service_Worker_API)
- [web.dev — The service worker lifecycle](https://web.dev/articles/service-worker-lifecycle)
- [React Router — Route lazy](https://reactrouter.com/start/data/route-object#lazy)
- [npm — Provenance](https://docs.npmjs.com/generating-provenance-statements)

**Explore further**
- Open the developer tools at Application → Service workers and Cache storage. Change a text, run `pnpm stack:up` and
  reload. Which files does the new worker fetch, and why not all of them?

## Step 3.1 — CSV export (2026-12-31)

**What was built:** "Export all" and "Export current view" download transactions as a CSV file that spreadsheets open
safely. The server needs the same memory for 50,000 rows as for 500.

**Concepts used**
- Cursor: normally the PostgreSQL driver loads a whole result into memory. With a fetch size and an open transaction it
  gets 500 rows at a time (`TransactionSearch.forEach`).
- `StreamingResponseBody`: Spring calls it with the output stream, on another thread, after the controller has returned
  (`ExportController`).
- Committed response: once the first bytes are sent, status and headers are final. An error can only break the connection.
- CSV injection: a spreadsheet runs a cell that begins with `=`, `+`, `-` or `@`. An apostrophe in front makes it text
  (`CsvWriter`).
- Byte order mark: three bytes at the start tell Excel that the file is UTF-8.
- Blob URL: a temporary address for data in the browser's memory. It keeps the memory until it is revoked (`download.ts`).

**Decisions and trade-offs:** [ADR 0020](adr/0020-streaming-csv-export.md).

**Gotchas hit**
- Exports over 500 rows failed with `portal "C_1" does not exist`. Reading alone worked, and so did small exports. The log
  of PostgreSQL showed a `COMMIT` in the middle: Spring Session saves the session when the response begins, and its
  transaction manager committed ours.
- The first fix, `out.flush()`, changed nothing: Spring's stream ignores it. The new check in `SecurityConfig` showed
  that at once, where before there was only a strange database error.
- When a row failed, the first version added an error as JSON to the half-finished CSV and ended normally.
- TanStack Query drops the callbacks of `mutate` when the component goes away. A user who left the page during an export
  would never have learned that it failed. The review found it.

**Official docs**
- [pgJDBC — Getting results based on a cursor](https://jdbc.postgresql.org/documentation/query/#getting-results-based-on-a-cursor)
- [Spring — Asynchronous requests](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-ann-async.html)
- [OWASP — CSV injection](https://owasp.org/www-community/attacks/CSV_Injection)
- [MDN — Blob URLs](https://developer.mozilla.org/en-US/docs/Web/URI/Reference/Schemes/blob)

**Explore further**
- The pool has 10 database connections. What happens to everybody else when ten people download a large export over a slow
  network? Which of these would help most: a limit on exports at the same time, a second pool, or a temporary file?

## Step 3.2 — CSV import (2026-12-31)

**What was built:** a CSV file, our own or one of the Monefy app, is uploaded, checked and shown. Only then does the user
import it, completely or not at all.

**Concepts used**
- Staging table: data waits in tables of its own until it is accepted (`import_jobs`, `import_rows`). Any instance of the
  app can finish what another one began.
- Multipart upload: a request body with several parts, each with its own headers. Spring reads it only when a controller
  asks for it (`resolve-lazily`).
- Strict decoder: Java normally replaces bytes that aren't UTF-8 with `�`. `newDecoder()` reports them instead
  (`CsvFileReader`).
- Set-based SQL: 1,000 rows travel as one JSON parameter, and PostgreSQL makes a table of it (`BulkTransactions`).
- Row lock: `SELECT … FOR UPDATE` makes a second commit wait for the first (`ImportStore.lockJobs`).
- Several RLS policies on one table are joined with OR. The purge has its own (`V6__purge_expired_imports.sql`).
- `@Scheduled`: runs a method regularly, in every instance (`ImportPurge`).

**Decisions and trade-offs:** [ADR 0021](adr/0021-staged-csv-import.md).

**Gotchas hit**
- Spring Security's CSRF check for SPAs also reads form fields. For an upload that means: the whole file is read before
  the sign-in is checked.
- Which spelling does a new category get if a file has "Ēdiens" and "ēdiens"? First it was random, because of a `HashMap`. A
  test found it. Now it is the first one in the file, as in the preview.
- Our JSON mapper refuses `null`, which is right for requests. The staged rows use the same mapper, and there an id may be
  missing.
- Vitest can't send files of the newest jsdom. The tests send forms of Node instead (`enableUploads`).

**Official docs**
- [Spring — Multipart](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-servlet/multipart.html)
- [PostgreSQL — Row security policies](https://www.postgresql.org/docs/18/ddl-rowsecurity.html)
- [PostgreSQL — Explicit locking](https://www.postgresql.org/docs/18/explicit-locking.html)
- [Spring — Scheduling](https://docs.spring.io/spring-framework/reference/integration/scheduling.html)

**Explore further**
- With three instances, the purge runs three times every 5 minutes. When would that be a problem, and what would you use
  then: a lock in the database (ShedLock), a Kubernetes `CronJob`, or an EventBridge schedule?

## Step 3.3 — Account export and restore (2027-01-01)

**What was built:** a user can download the whole account as one JSON file, and restore such a file: added to the current
data, or in place of it.

**Concepts used**
- Isolation level: `REPEATABLE READ` gives all queries of a transaction the same view of the database, as it was at the
  first query. The default, `READ COMMITTED`, looks again for each query (`AccountExport`).
- Pull parser: the code asks for the next JSON token, instead of getting a finished object tree. So it can stop at the
  first invalid entry (`AccountFileReader`).
- Memory amplification: a small file that becomes large objects. `{},{},{}…` is 3 bytes per entry on the wire and many
  times that as Java objects.
- Golden file: a file of version 1 that is kept in the repository (`test-data/export/v1.json`). It must stay restorable,
  whatever later versions write.
- Last writer wins: for equal ids, the newer `updatedAt` decides. Simple, but it depends on correct clocks, and one of
  two changes is lost.
- Advisory lock: a lock on a number instead of a row. Here it stops other category changes during a restore.

**Decisions and trade-offs:** [ADR 0022](adr/0022-account-export-and-restore.md).

**Gotchas hit**
- "Equal names" isn't the same in Java and PostgreSQL. The file's names are compared by the database, whose unique index
  decides in the end.
- Merging two lists by id is easy. The names are the hard part: they are unique too, and a rename can take the name of a
  category that only the other side has.
- The first merge went through the file from top to bottom, and its result depended on the order. The review found it: first
  decide the final state, then write it. Two categories that swap names need a step in between, because the unique index
  looks at every statement.
- If a server refuses an upload without reading it, the browser often shows a broken connection and not the 413. Tomcat
  reads up to `max-swallow-size` and throws it away.
- A test that removes `REPEATABLE READ` must fail. Ours did; without trying, we wouldn't know that it tests anything.

**Official docs**
- [PostgreSQL — Transaction isolation](https://www.postgresql.org/docs/18/transaction-iso.html)
- [PostgreSQL — Advisory locks](https://www.postgresql.org/docs/18/explicit-locking.html#ADVISORY-LOCKS)
- [Tomcat — HTTP connector (`maxSwallowSize`)](https://tomcat.apache.org/tomcat-11.0-doc/config/http.html)

**Explore further**
- A file of version 2 has a new field for transactions. What must the reader do with files of version 1, and why is it
  useful that version 1 refuses a file of version 2, instead of ignoring the field it doesn't know?

## Step 4.1 — Observability (2027-01-01)

**What was built:** JSON logs, metrics and traces of every request, without personal data, and an optional part of the local
stack that shows them: `pnpm stack:up --observability`.

**Concepts used**
- Logs, metrics, traces: metrics say *that* something is slow, traces *where*, logs *why*. `trace.id` in each log line
  connects them.
- Observation: one instrumentation gives a timer (metric) and a span (trace). `@Observed` on a service is enough
  (`TransactionService`).
- RED: rate, errors, duration, the three numbers for each endpoint (`infra/docker/observability/grafana/dashboards`).
- Histogram: the app counts requests in buckets of duration, and Prometheus computes p95 from them. Percentiles of several
  instances can't be averaged, buckets can be added.
- Cardinality: each combination of label values is its own time series in memory. So the label is
  `/transactions/{transactionId}`, never the path.
- OTLP and the collector: the app speaks one protocol; the collector knows where traces go (Jaeger now, X-Ray later).
- Pull and push: Prometheus fetches metrics from port 8081; the app sends traces.
- Context propagation: an export is written by another thread. Trace and log ids are in thread-locals, so they must be
  carried over (`propagate-context`, `ObservabilityConfiguration`).
- ECS here is the *Elastic Common Schema* (names of log fields), not Amazon's container service.

**Decisions and trade-offs:** [ADR 0023](adr/0023-observability.md).

**Gotchas hit**
- Two tests passed although the protection was switched off. Spring Boot disables the passing on of trace ids in tests, and
  PostgreSQL hides the row in an error if row-level security applies to the table. Now both tests fail without it.
- The second one was worth it: `users` has no row-level security, so an error there would have logged the e-mail address.
- An exception's message is data too: a restore with a wrong amount put the amount into a span, although the log was clean.
  The review found it.
- Spring's filter that starts the trace ends it after ours. The line about the request must be written inside it, or it has
  no trace id.
- Grafana's data source for Jaeger doesn't work with Jaeger 2.23, which removed the old API.

**Official docs**
- [Spring Boot — Observability](https://docs.spring.io/spring-boot/reference/actuator/observability.html)
- [Prometheus — Histograms and summaries](https://prometheus.io/docs/practices/histograms/)
- [OpenTelemetry — Traces](https://opentelemetry.io/docs/concepts/signals/traces/)
- [Elastic Common Schema](https://www.elastic.co/docs/reference/ecs)

**Explore further**
- Open the trace of a transaction search in Jaeger. Which SQL statements run before the service, where do they come from, and
  what would a session store in memory (or Redis) change?

## Step 4.2 — Resilience and runtime behaviour (2027-01-02)

**What was built:** the app can be stopped while it works without losing a request, says when it can't work, and never waits
for ever. `pnpm stack:resilience` proves it on the real containers.

**Concepts used**
- `SIGTERM` and `SIGKILL`: the first asks a process to end, the second ends it. Docker, ECS and Kubernetes send the first, wait
  for some time, then send the second. Exit code 143 means the first was enough (128 + 15), 137 that it was killed (128 + 9).
- Graceful shutdown: no new requests, finish the running ones (`spring.lifecycle.timeout-per-shutdown-phase`). It works only
  if Docker waits longer (`stop_grace_period` in `compose.yaml`).
- Liveness and readiness: "restart me" and "send me requests". Without a database the app is alive but not ready
  (`management.endpoint.health.group.readiness`, `DatabaseHealthIndicator`).
- Pool size and virtual threads: with 200 platform threads, the threads were the limit. Virtual threads remove it, and the
  connection pool becomes the limit. A larger pool doesn't make a database with 2 cores faster.
- Semaphore: a fixed number of places. Exports take one of four, so slow downloads can't take all connections (`Downloads`).
- Pool deadlock: if each request needed two connections, ten requests could each hold one and wait for ever. The test proves
  that one is enough, by giving the app only one.
- `MaxRAMPercentage`: the JVM reads the container's memory limit and sizes the heap from it. The rest is for classes, compiled
  code and threads. If the sum passes the limit, the kernel kills the container (`OOMKilled`).

**Decisions and trade-offs:** [ADR 0024](adr/0024-shutdown-probes-pool-and-memory.md).

**Gotchas hit**
- `server.shutdown=graceful` was there since Step 0.2, but Docker would have killed the app after 10 s, before the 20 s
  (Spring Boot's default was 30) were over.
- Spring Security waits 30 s to connect to the provider and 30 s for its answer. For the provider's keys it reads two old system
  properties of the JDK; for the discovery document the values are fixed, so we fetch that ourselves.
- Spring Boot's own database check has no time limit. With a database that hangs, the probe hung for 30 s, but only if the
  connection had been used within the last 500 ms, because the pool tests older ones itself. So the test passed once and failed
  the next time; now it always takes that path.
- Timeouts must fit together. Our first socket timeout (30 s) was shorter than the 60 s that deleting a large account may take,
  so the driver would have given up on a healthy query. The review found it.
- During the test even `GET /info`, which needs no data, had to wait: with a session cookie, each request loads the session from
  the database first. When the pool is empty, everything waits.
- The heap isn't all of the memory. 75% for it is the usual advice, and was too much for 1 GB. We noticed only after switching
  swap off, because Docker's `mem_limit` alone allows as much swap on top.
- A test that can't fail proves nothing. With `SERVER_SHUTDOWN=immediate`, the script reports 502s, as it should.

**Official docs**
- [Spring Boot — Graceful shutdown](https://docs.spring.io/spring-boot/reference/web/graceful-shutdown.html)
- [HikariCP — About pool sizing](https://github.com/brettwooldridge/HikariCP/wiki/About-Pool-Sizing)
- [Kubernetes — Liveness, readiness and startup probes](https://kubernetes.io/docs/concepts/configuration/liveness-readiness-startup-probes/)

**Explore further**
- Set `stop_grace_period: 1s` and run `pnpm stack:resilience`. Which checks fail, and what is the exit code now?
