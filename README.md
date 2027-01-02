# Budget Cloud (IWA-3)

A personal budget web app with a **Java / Spring Boot REST backend**, **PostgreSQL**, a **React SPA**, and
OIDC sign-in, built to run locally with Docker Compose, on **AWS (ECS Fargate)**, and on **Kubernetes
(EKS)**.

It is a server-centric rebuild of [IWA-2](../IWA-2) (a local-first, encrypted, offline PWA). The features
are the same; the architecture is deliberately different, because the goal of this project is to **learn
cloud-native Java, AWS, containers and Kubernetes** by building something real end to end.

> **Status:** the backend API is complete (Phase 1); the web UI covers transactions, categories and the dashboard (Phase 2, milestone M1). An AI coding agent builds it step by step from
> [BUILD_PLAN.md](BUILD_PLAN.md). Progress is tracked in [BUILD_PLAN.md §10](BUILD_PLAN.md#10-progress-tracker).

## Documents

| File | Audience | What it is |
|---|---|---|
| [AGENTS.md](AGENTS.md) / [CLAUDE.md](CLAUDE.md) | AI agent | Entry point: read order, non-negotiables, teaching mode |
| [BUILD_PLAN.md](BUILD_PLAN.md) | agent + owner | Scope, architecture decisions, domain model, security baseline, cost guardrails, all build steps, tracker |
| [TEST_PLAN.md](TEST_PLAN.md) | agent | Test strategy, tools, what to test, security tests, CI pipelines, tests per step |
| [SECURITY.md](SECURITY.md) | everyone | Threat model (STRIDE), auth/session design, AWS security, vulnerability reporting |
| [docs/architecture.md](docs/architecture.md) | agent + owner | System context, REST API conventions and endpoints, module layout, deployment topologies |
| [docs/learning-path.md](docs/learning-path.md) | owner | What each phase teaches, reading list, certification mapping |
| [docs/learning-journal.md](docs/learning-journal.md) | owner | Written by the agent after every step: concepts, trade-offs, links |
| [docs/adr/](docs/adr/) | everyone | Architecture decision records made during the build |

## How to start the build

1. Open this folder in Claude Code (or another agent).
2. Say: **"Start the next step of BUILD_PLAN.md."** The agent reads AGENTS.md, gets the first
   unchecked step with `pnpm step`, and works only on that.
3. Review each step's commit and its journal entry. Steps marked 🧑 HUMAN need you (an AWS account, a
   domain, an approval).

## Stack at a glance

| Layer | Technology |
|---|---|
| Backend | Java 25 (LTS), Spring Boot 4 (Web MVC on virtual threads, Security, Data JPA / Hibernate 7, Session JDBC, Actuator), Spring Modulith, Flyway, Gradle (Kotlin DSL) |
| API | REST, contract-first OpenAPI 3.1 (`api/openapi.yaml`), RFC 9457 problem details, ETags, idempotency keys |
| Database | PostgreSQL 18 with row-level security |
| Frontend | React 19 + TypeScript + Vite, TanStack Query/Table, React Hook Form + Zod, Tailwind + shadcn/ui, Recharts, i18next; typed client generated from OpenAPI |
| Auth | OIDC Authorization Code + PKCE, Backend-for-Frontend session cookie; Keycloak (local), Amazon Cognito (AWS) |
| Local | Docker Compose: Postgres, Keycloak, Caddy, app |
| AWS | ECR, ECS Fargate (Graviton), internal ALB, CloudFront + VPC origin, S3, RDS PostgreSQL (IAM auth), Cognito, Secrets Manager, KMS, WAF, CloudWatch, X-Ray/OpenTelemetry |
| IaC / CD | Terraform (or OpenTofu), GitHub Actions with OIDC to AWS |
| Kubernetes | kind (local), Helm, Argo CD, EKS, AWS Load Balancer Controller, External Secrets, Pod Identity |
| Tests | JUnit 6 + AssertJ + jqwik, Testcontainers, Spring Modulith/ArchUnit, PIT, Vitest + RTL + MSW, Playwright + axe, Gatling, OWASP ZAP |

## Requirements (installed during Phase 0)

- JDK 25 (Temurin or Corretto), Node.js 24 LTS, pnpm, Docker Desktop, Git
- Later: AWS CLI v2, Terraform ≥ 1.10 (or OpenTofu), kubectl, Helm, kind

## Backend (`backend/`)

Needs JDK 25 (`JAVA_HOME`) and Docker running (integration tests and `bootTestRun` use Testcontainers).

```powershell
cd backend
.\gradlew.bat check          # format, Error Prone/NullAway, SpotBugs, unit + integration tests, coverage
.\gradlew.bat bootTestRun    # app on :8080, Actuator on :8081, Postgres and Keycloak in containers
.\gradlew.bat spotlessApply  # fix formatting
```

Health: `http://localhost:8081/actuator/health/liveness`. Adding a dependency: see
[ADR 0002](docs/adr/0002-backend-build-conventions.md#consequences).

### Example requests (`backend/http/`)

The `.http` files run in IntelliJ's HTTP client (environment `dev` for `bootTestRun`, `stack` for Compose).
Sign in with the browser, copy the cookies `__Host-SESSION` and `XSRF-TOKEN` from its developer tools, and
save them in `backend/http/http-client.private.env.json`, which Git ignores:

```json
{ "dev": { "session": "…", "csrf": "…" } }
```

Some requests use values from the ones above them, so run each file from the top.

## Frontend (`frontend/`)

Needs Node 24 and pnpm (the version pinned in `package.json` is fetched automatically).

```powershell
pnpm install
pnpm dev                                              # http://localhost:5173, proxies /api, /oauth2, /login, /logout to :8080
pnpm --filter frontend lint                           # ESLint, incl. the security bans
pnpm --filter frontend typecheck
pnpm --filter frontend test                           # Vitest: unit, component, MSW, lint self-tests
pnpm --filter frontend build
pnpm --filter frontend bundle                         # after a build: size budget (250 KB initial JS), no test code
pnpm --filter frontend format                         # Prettier
```

Run the backend (`.\gradlew.bat bootTestRun` in `backend/`) alongside `pnpm dev` for API calls. Open
http://localhost:5173 and sign in as `alice` / `alice-dev-only` (dev-only).

## API contract (`api/`) and the full check

`api/openapi.yaml` is the source of truth for the REST API: change it first, then the code
(see [docs/architecture.md §4](docs/architecture.md#4-rest-api)). Backend interfaces/DTOs and frontend
types are generated from it on every build and never committed.

```powershell
pnpm lint:api        # Redocly lint of the contract
pnpm codegen:drift   # regenerate everything; fails if the working tree changes
pnpm check           # the always-green gate: api, backend (gradlew check), frontend (lint, typecheck, test, build, bundle)
pnpm check frontend  # only some groups: api, backend, frontend, e2e
pnpm check --verbose # print everything (default in CI); otherwise full logs are in build/check/
```

`pnpm check` needs Docker running (backend integration tests use Testcontainers).

## Local stack (Docker Compose)

Everything in containers, the way it will run in the cloud: PostgreSQL, Keycloak, the backend (plus a
one-shot `migrate` container for Flyway) and Caddy serving the SPA and proxying the API
([docs/architecture.md §6.1](docs/architecture.md#61-local-docker-compose--phase-04)). Needs Docker
Desktop running.

```powershell
pnpm stack:up            # build images, start, wait until healthy (creates .env from .env.example)
pnpm stack:smoke         # health, non-root, image size and content, §6.3 headers, API, CSRF, sign-in redirect, issuer
pnpm stack:resilience    # stops the app under load and then the database; about 30 s, changes no data
pnpm stack:scan          # Trivy: fails on fixable CRITICAL vulnerabilities
pnpm stack:up --observability   # the same, with tracing on, and Jaeger, Prometheus and Grafana
pnpm stack:logs app      # follow one service's logs
pnpm stack:down          # stop (keeps data); add --volumes to delete the data too
```

Open https://localhost:8443 and sign in.

| What | Where |
|---|---|
| App (SPA + API) | https://localhost:8443 |
| Keycloak (admin console at `/admin`) | http://keycloak.localhost:8180 |
| Dev users of realm `budget` | `alice`, `bob`: passwords in `.env` (dev-only) |
| PostgreSQL (`budget_owner`, `budget_app`) | `127.0.0.1:5432`, database `budget` |
| With `--observability`: dashboard "Budget app" (Grafana) | http://localhost:3000 |
| With `--observability`: traces of service `budget` (Jaeger) | http://localhost:16686 |
| With `--observability`: Prometheus | http://localhost:9090 |

Logs are JSON, one object per line. The `X-Request-Id` header of a response leads to its lines (`request.id`), and those to
the trace (`trace.id`).

**Trust Caddy's local certificate (once per machine).** Without it the app works, but it can't be installed or start
offline: browsers accept a service worker only over a trusted connection. Caddy signs `localhost` with its own CA, which
your browser does not know yet. Antivirus with HTTPS scanning (e.g. Avast Web Shield) replaces untrusted
certificates with its own "untrusted" one, so trust Caddy's root for your Windows user (no admin rights
needed; the stack must be running):

```powershell
docker compose --env-file .env -f infra/docker/compose.yaml cp web:/data/caddy/pki/authorities/local/root.crt caddy-local-root.crt
```

```powershell
certutil -user -addstore Root caddy-local-root.crt
```

The root lives in the `caddy_data` volume: after `pnpm stack:down --volumes` Caddy makes a new one.
Remove the old one in `certmgr.msc` (Current User → Trusted Root Certification Authorities).

## End-to-end tests (`e2e/`)

Playwright drives a real browser against the running stack: same images, headers and sign-in as production.

```powershell
pnpm --filter e2e exec playwright install chromium    # once, and after a Playwright update
pnpm stack:up
pnpm test:e2e                                         # Chromium; test:a11y and test:security run a part
```

Tests that change settings or delete an account create their own Keycloak user, so the data of `alice` and
`bob` stays as it is. Every test also fails on console errors, CSP violations, requests to other origins and
unexpected browser storage or cookies (`e2e/fixtures/guard.ts`). `E2E_BASE_URL` points the tests at another
address, `E2E_COMPOSE_PROJECT` (default `budget`) at the Compose project whose logs they read. A failed local run keeps a trace in `e2e/test-results`; it contains session cookies, so don't share it.

## Continuous integration (`.github/workflows/`)

Every pull request and every push to `main` runs [`ci.yml`](.github/workflows/ci.yml): `pnpm check`,
the images (amd64; arm64 too on `main`) with a Trivy gate, the Compose smoke test and the E2E tests, and gitleaks,
OSV-Scanner, Semgrep and Trivy fs. [`codeql.yml`](.github/workflows/codeql.yml) runs CodeQL. Dependency
updates come from Renovate ([`renovate.json`](renovate.json)) as pull requests that must pass CI.
Decisions: [ADR 0006](docs/adr/0006-ci-pipeline-and-dependency-updates.md).
