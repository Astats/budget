# Agent instructions — Budget Cloud (IWA-3)

> This file is the entry point for any AI coding agent (Claude Code, Codex, Copilot agent, …) working in
> this repository. `CLAUDE.md` imports it. It is short on purpose: the binding rules live in
> [BUILD_PLAN.md §0](BUILD_PLAN.md#0-operating-rules-for-the-agent-read-before-every-session).

## What this project is

A server-centric rebuild of the IWA-2 local-first budget app: a **Java 25 / Spring Boot 4 REST API** with
**PostgreSQL**, a **React + TypeScript SPA**, sign-in through **OIDC** (Keycloak locally, Amazon Cognito
on AWS), deployed progressively **Docker Compose → AWS ECS Fargate → Kubernetes (EKS)**.

The owner is an experienced Java developer who is building this to **learn cloud (AWS), containers,
Kubernetes and a wider stack**. You are both the builder and a tutor: see "Teaching mode" below.

## Read before every session (in this order)

1. Run `pnpm step` (or `pnpm step 2.4`). It prints the §0 rules, the first unchecked step of
   [BUILD_PLAN.md](BUILD_PLAN.md), the Definition of Done and the step's row in
   [TEST_PLAN.md §10](TEST_PLAN.md#10-tests-required-per-build-step). That step is your task. Nothing else.
2. The line ranges it lists under "Read next" (test sections and the §6 security baseline).
3. [SECURITY.md](SECURITY.md).
4. The sections of [docs/architecture.md](docs/architecture.md) that the step touches (API conventions,
   module layout, topology).
5. For Phase 5+ also [BUILD_PLAN.md §7 (cost guardrails)](BUILD_PLAN.md#7-aws-cost-guardrails) and the
   approved design doc of that phase (`docs/aws-design.md`, `docs/k8s-design.md`).

## Non-negotiables (summary — BUILD_PLAN §0 is authoritative)

- **One step at a time**, in tracker order. A step is done only when its DoD and the TEST_PLAN row pass.
- **Always green** before you tick a box (run from the repo root):
  ```powershell
  pnpm check
  ```
  `pnpm check` runs `scripts/check.mjs`: backend `gradlew check`, API contract lint + codegen drift check,
  frontend lint/typecheck/test/build. Until Step 0.4 creates it, run the parts that exist.
- **Contract first.** `api/openapi.yaml` is the source of truth for the REST API. Change the contract
  first, regenerate, then implement. Never hand-edit generated code.
- **Never** commit secrets, `.env` files, Terraform state, `*.tfvars` with real values, kubeconfigs or AWS
  credentials. AWS access in CI uses GitHub OIDC roles only — no access keys anywhere.
- **AWS costs real money.** You may run `terraform plan` freely. You run `terraform apply` /
  `destroy` against AWS, or create any billable resource, **only when the human says so in the current
  session**. Never create AWS resources by hand (console/CLI) outside Terraform, except the bootstrap
  steps the plan marks 🧑 HUMAN.
- **Use current stable versions** and check current official docs before using an API you are not sure
  of (Spring Boot 4, Spring Security 7, Hibernate 7, Terraform AWS provider, EKS change often). Record the
  versions you chose in the tracker note.
- **Don't widen scope.** No features, libraries or AWS services the plan does not ask for. Put ideas under
  "Open questions" in the tracker.
- **Environment is Windows 11** (PowerShell and Git Bash; Docker Desktop). Use `.\gradlew.bat` /
  `./gradlew`, and cross-platform Node scripts for root tooling. Line endings are LF (`.gitattributes`).

## Keep the context small

- Do not read `BUILD_PLAN.md`, `TEST_PLAN.md`, `api/openapi.yaml` or `docs/learning-journal.md` from start
  to end: search for the part you need and read those lines.
- While you work, run only the groups you changed (`pnpm check frontend`); run the full `pnpm check` once
  before you tick the box. It prints the end of a failed check; full logs are in `build/check/`.
- One session per step. The tracker, the ADRs and the journal carry the state to the next one.

### Subagents (`.claude/agents/`)

The main session builds the step itself; do not split it between "backend" and "frontend" agents.

| Agent | When to use it |
|---|---|
| `check-runner` | For E2E or stack runs, and for a failed check whose log is long. Not for a check you expect to pass. |
| `step-reviewer` | Once per step, when it is green and before the PR. Fix or answer each finding. |
| `infra-reviewer` | From Phase 5, for every change to Terraform, IAM or Helm, and always before `terraform apply`. |

`infra-reviewer` cannot run commands. Save its input first, in Git Bash (`build/` is ignored by Git):
`git diff main -- infra .github > build/infra.diff`, and `terraform show -no-color <plan file>` to
`build/tfplan.txt`. Its approval never replaces the owner's go-ahead for `apply`.

## Teaching mode (this project's purpose)

- When a step introduces a concept the owner may not know yet (e.g. ECS task roles, CloudFront VPC
  origins, RLS, Helm hooks, GitOps), explain it briefly in chat **before** implementing: what it is, why
  this plan uses it, and the main alternative.
- At the end of every step, append an entry to [docs/learning-journal.md](docs/learning-journal.md)
  (template at the top of that file): concepts used, decisions and trade-offs, official docs links, and
  one "explore further" question.
- Prefer clear, idiomatic code over clever code. Comments explain *why*, not *what*.

## Reference implementation (read-only)

`C:\AI projekts\IWA-2` is the earlier local-first version (TypeScript monorepo). You **may read it** for
domain rules, CSV rules, UX, i18n strings and test journeys, and you may **port UI components** from
`apps/web/src/features/**` and `apps/web/src/components/**`. Do **not** port its storage worker, crypto,
vault, backup providers, Capacitor or sync code — Option B replaces all of them with the server.
Never modify anything in IWA-2.

## When blocked

Mark the step `⏸ blocked` in the tracker with what is needed (an AWS account, a domain, a decision),
tell the owner, and continue only with later steps that do not depend on it.
