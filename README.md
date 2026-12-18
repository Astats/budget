# Budget Cloud (IWA-3)

A personal budget web app with a **Java / Spring Boot REST backend**, **PostgreSQL**, a **React SPA**, and
OIDC sign-in, built to run locally with Docker Compose, on **AWS (ECS Fargate)**, and on **Kubernetes
(EKS)**.

It is a server-centric rebuild of [IWA-2](../IWA-2) (a local-first, encrypted, offline PWA). The features
are the same; the architecture is deliberately different, because the goal of this project is to **learn
cloud-native Java, AWS, containers and Kubernetes** by building something real end to end.

> **Status:** planning complete, nothing built yet. An AI coding agent builds it step by step from
> [BUILD_PLAN.md](BUILD_PLAN.md). Progress is tracked in [BUILD_PLAN.md §10](BUILD_PLAN.md#10-progress-tracker).

## Documents

| File | Audience | What it is |
|---|---|---|
| [AGENTS.md](AGENTS.md) / [CLAUDE.md](CLAUDE.md) | AI agent | Entry point: read order, non-negotiables, teaching mode |
| [BUILD_PLAN.md](BUILD_PLAN.md) | agent + owner | Scope, architecture decisions, domain model, security baseline, cost guardrails, all build steps, tracker |
| [TEST_PLAN.md](TEST_PLAN.md) | agent | Test strategy, tools, what to test, security tests, CI pipelines, tests per step |
| [SECURITY.md](SECURITY.md) | everyone | Threat model (STRIDE), auth/session design, AWS security, vulnerability reporting |
| [docs/architecture.md](docs/architecture.md) | agent + owner | System context, REST API conventions and endpoints, module layout, deployment topologies |
| [docs/learning-path.md](docs/learning-path.md) | owner | What each phase teaches, 🎓 exercises, reading list, certification mapping |
| [docs/learning-journal.md](docs/learning-journal.md) | owner | Written by the agent after every step: concepts, trade-offs, links |
| [docs/adr/](docs/adr/) | everyone | Architecture decision records made during the build |

## How to start the build

1. Open this folder in Claude Code (or another agent).
2. Say: **"Start the next step of BUILD_PLAN.md."** The agent reads AGENTS.md, finds the first unchecked
   step, and works only on that.
3. Review each step's commit and its journal entry. Steps marked 🧑 HUMAN need you (an AWS account, a
   domain, an approval); steps marked 🎓 LEARN are ones you may want to try yourself first.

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
.\gradlew.bat bootTestRun    # app on :8080, Actuator on :8081, Postgres in a container
.\gradlew.bat spotlessApply  # fix formatting
```

Health: `http://localhost:8081/actuator/health/liveness`. Adding a dependency: see
[ADR 0002](docs/adr/0002-backend-build-conventions.md#consequences).

## Frontend (`frontend/`)

Needs Node 24 and pnpm (the version pinned in `package.json` is fetched automatically).

```powershell
pnpm install
pnpm dev                                              # http://localhost:5173, proxies /api, /oauth2, /login, /logout to :8080
pnpm --filter frontend lint                           # ESLint, incl. the security bans
pnpm --filter frontend typecheck
pnpm --filter frontend test                           # Vitest: unit, component, MSW, lint self-tests
pnpm --filter frontend build
pnpm --filter frontend format                         # Prettier
```

Run the backend (`.\gradlew.bat bootTestRun` in `backend/`) alongside `pnpm dev` for API calls.

## API contract (`api/`) and the full check

`api/openapi.yaml` is the source of truth for the REST API: change it first, then the code
(see [docs/architecture.md §4](docs/architecture.md#4-rest-api)). Backend interfaces/DTOs and frontend
types are generated from it on every build and never committed.

```powershell
pnpm lint:api        # Redocly lint of the contract
pnpm codegen:drift   # regenerate everything; fails if the working tree changes
pnpm check           # the always-green gate: api, backend (gradlew check), frontend (lint, typecheck, test, build)
pnpm check frontend  # only some groups: api, backend, frontend
```

`pnpm check` needs Docker running (backend integration tests use Testcontainers).
