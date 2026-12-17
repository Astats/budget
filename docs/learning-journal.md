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
