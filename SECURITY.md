# Security

> Initial version written with the plan (2026-12-17). The agent keeps it current: every step that adds an
> asset, a trust boundary, an origin, an AWS service or a new control updates this file
> (BUILD_PLAN §6.5). Sections marked *(planned)* describe the design until the step that implements it.

## Reporting a vulnerability

Please do not open a public issue. Report privately through GitHub's "Report a vulnerability"
(private vulnerability reporting must be enabled on the repository in Step 0.6) with steps to reproduce.
Expect an acknowledgement within 7 days. This is a personal learning project without a bug bounty.

## Threat model (STRIDE)

### Assets

| Asset | Where it lives | Why it matters |
|---|---|---|
| Users' financial data (transactions, notes, categories) | PostgreSQL (RDS), exports in transit | Confidentiality and integrity of personal finances |
| Session cookies (`__Host-SESSION`) | Browser (HttpOnly), Postgres (Spring Session) | Whoever holds one acts as the user |
| IdP tokens | ID token: server-side session. Access and refresh tokens: discarded at sign-in (ADR 0009) | Never reach the browser (BFF) |
| OIDC client secret | Secrets Manager / `.env` locally / External Secret | Lets an attacker impersonate the app to the IdP |
| Database credentials | RDS-managed master secret (migrations only); app uses IAM auth tokens | Full data access |
| AWS credentials and roles | IAM Identity Center (humans), GitHub OIDC roles (CI), task roles / Pod Identity (workloads) | Control of the infrastructure and data |
| Terraform state | S3 state bucket (KMS) | Contains resource details and possibly secrets |
| Container images and the build pipeline | GitHub Actions, ECR | Supply-chain compromise = code execution in production |
| Audit log | PostgreSQL | Detection and accountability |

### Trust boundaries

```
 Browser (SPA) ──HTTPS──▶ Edge: Caddy (local) / CloudFront + WAF (AWS) / Ingress (k8s)
                               │  static files ──▶ S3 (OAC)            
                               └─ /api, /oauth2, /login ──▶ internal ALB (VPC origin) ──▶ App (ECS/EKS)
 App ──TLS──▶ RDS PostgreSQL (IAM auth, RLS)        App ──HTTPS──▶ OIDC provider (Keycloak / Cognito)
 Browser ──HTTPS──▶ OIDC provider (sign-in pages)   GitHub Actions ──OIDC──▶ AWS IAM roles ──▶ ECR/ECS/S3/Terraform state
 Human admin ──SSO+MFA──▶ AWS console/CLI
```

1. Internet ↔ edge (untrusted clients, bots).
2. Edge ↔ app (only CloudFront can reach the internal ALB; the app trusts `X-Forwarded-*` only from the
   configured proxy).
3. App ↔ database (app role is non-owner, RLS enforced; migrations run separately as owner).
4. App/browser ↔ IdP (OIDC; the IdP is trusted for identity only).
5. CI ↔ AWS (OIDC federation, branch/environment-scoped roles).
6. Human ↔ AWS (SSO with MFA; root locked away).

### Threats and mitigations

| # | STRIDE | Threat | Mitigations | Tests |
|---|---|---|---|---|
| T1 | I/E | **BOLA/IDOR**: user B reads or changes user A's data by guessing/obtaining ids | Session-derived user only; all queries scoped (Hibernate `@TenantId` + repository methods); **Postgres RLS** with `FORCE`; 404 for foreign ids; UUIDv7 ids | SEC-A01, SEC-A12, J8 |
| T2 | S | Session hijacking | `HttpOnly`, `Secure`, `__Host-` cookie; TLS everywhere; idle 30 min / absolute 12 h; rotation on login; no tokens in the browser | SEC-A02, A05, W07, J7 |
| T3 | T | CSRF | SPA CSRF tokens (cookie → header) on every state-changing request; `SameSite=Lax`; JSON-only bodies (415 otherwise) except for uploads, and the token is read only from the header, so an upload is not parsed before it is checked (ADR 0021) | SEC-A03 |
| T4 | T/I | XSS leading to data theft or actions | React escaping; banned sinks (lint); strict CSP without `unsafe-inline`/`unsafe-eval`; no third-party scripts; notes are plain text | SEC-W01, W02, W05 |
| T5 | T | SQL injection | JPA/`JdbcClient` parameters only; allow-listed sort keys; escaped `ILIKE`; Semgrep rules | §4.3 query tests |
| T6 | T | Mass assignment / over-posting | Generated DTOs with writable fields only; unknown properties rejected | SEC-A07 |
| T7 | D | Resource exhaustion (huge bodies, CSVs, pages, slow queries, request floods) | Request bodies ≤ 64 KB, CSV uploads ≤ 5 MB, account files ≤ 20 MB (read entry by entry, ADR 0022), 50,000 rows, 1,000 cells per row and 500 characters per cell, page cap, statement timeout, exports streamed with at most 2 minutes each (ADR 0020) and 4 at once per instance, because each holds a database connection; no wait for the database or the identity provider without an end (ADR 0024), Bucket4j per user (in memory, per instance), WAF rate rule per IP, ECS/HPA autoscaling caps | SEC-A06, A08, C08 |
| T8 | S | OIDC flow attacks (code interception, CSRF on login, token substitution) | Authorization Code + PKCE S256, `state`, `nonce`, full ID-token validation (iss/aud/exp/signature), exact redirect URIs registered at the IdP; redirects built from configuration, never from `Host` | SEC-A13 |
| T9 | I | Sensitive data in logs, traces or URLs | Redaction test over logs and traces; the request log has the route, not the path; no PostgreSQL error details; traces without SQL parameters and exception messages; incoming trace ids ignored (ADR 0023); search term only in bodies (ADR 0017); Caddy's access log has no headers, and no query strings on auth paths; trace attributes exclude bodies; the local Grafana, Jaeger and Prometheus listen on loopback only | SEC-A09, W04 |
| T10 | I | Information disclosure via errors | `ProblemDetail` with generic messages and codes; no stack traces/SQL | SEC-A10 |
| T11 | T | CSV formula injection when exported files are opened in spreadsheets | Prefix escaping (bijective) on export (`CsvWriter`); not for programs that split at semicolons (ADR 0020) | SEC-W10 |
| T12 | T/D | Malicious import/restore files | Row-by-row parse with limits, strict UTF-8, full validation before write, single transaction; the content decides, not the declared type; uploads stay in memory, staged rows are deleted after 30 minutes (ADR 0021); ids in an account file are compared only with the user's own rows, and added rows get new ids (ADR 0022) | SEC-W11, SEC-A15, §4.5 |
| T13 | R | User denies actions / admin can't investigate | Audit log for sign-in, failed sign-in, logout, session expiry (absolute), account deletion, data export, import and restore (no sensitive payloads); CloudTrail for infrastructure | §4.4, SEC-C12 |
| T14 | E | Compromised CI or dependency (supply chain) | Pinned versions + lockfiles; pnpm refuses versions with less proof of origin than before (`trustPolicy`) + Gradle dependency verification; Renovate with review; actions pinned by SHA; OSV/Trivy/CodeQL/Semgrep; images built only in CI; immutable ECR tags; deploy by digest; SBOMs | SEC-C10, CI gates |
| T15 | E | Leaked AWS credentials | No long-lived keys anywhere; OIDC-federated CI roles limited by branch/environment; SSO + MFA; least-privilege task roles / Pod Identity | SEC-C04, C05, K03 |
| T16 | I | Public exposure of infrastructure (DB, ALB, buckets) | Private subnets, internal ALB behind CloudFront VPC origin, S3 public access block + OAC, security groups referencing security groups | SEC-C01, C02, C03 |
| T17 | I | Terraform state disclosure | Encrypted, versioned, TLS-only bucket; access limited to plan/deploy roles and admin | §6.4 BUILD_PLAN |
| T18 | D | Loss of data (bug, operator error, region issue) | RDS automated backups + PITR (7 days staging), restore drill, user-facing JSON export; deletion protection in prod | Restore drill (6.7) |
| T19 | S | Clickjacking | `frame-ancestors 'none'` | SEC-W08 |
| T20 | E | Container escape / lateral movement | Non-root, read-only root FS, dropped capabilities, minimal base image, NetworkPolicies (k8s), security groups (ECS) | SEC-K01, K02 |

## Authentication and sessions

- Backend-for-Frontend: Spring Security `oauth2Login`, Authorization Code + PKCE, confidential client.
- IdP: Keycloak (local/E2E, dev-only users and secrets), Amazon Cognito (AWS). Brute-force protection is
  the IdP's responsibility: Keycloak brute-force detection on; Cognito — record the tier and which threat
  protection features are enabled in Step 6.3.
- Session: Spring Session JDBC; cookie `__Host-SESSION; Secure; HttpOnly; SameSite=Lax; Path=/`; idle
  30 min, absolute 12 h; rotation on login; stored in Postgres.
- Logout ends the session and returns the IdP's logout URL. It contains no token, so Keycloak asks the
  user to confirm.
- Access and refresh tokens are discarded. The e-mail is kept only if the IdP says it is verified.
- Deleting the account removes the user's data and all their sessions. An audit entry without a user remains.
- Known limit: disabling a user at the IdP doesn't end a running session (at most 12 h).
- Rate limit: 300 requests per minute and user, plus 10 imports/restores per hour → `429` with
  `Retry-After`. Requests without a session are limited only at the edge (Step 6.5).
- CSRF: `XSRF-TOKEN` cookie → `X-XSRF-TOKEN` header (Spring Security SPA mode).
- API calls without a session → `401 application/problem+json`, never a redirect; the SPA shows a sign-in screen that links to the sign-in endpoint.
- The SPA forgets all user data when a call returns 401, at sign-out, and when the session's end passes without
  activity. A page the browser restores for the back button is loaded again. The SPA never polls, because that
  would keep an unattended session alive (ADR 0014).

## Authorization and multi-tenancy *(planned — Steps 1.2–1.5)*

- Every user-owned row has `user_id`; the user always comes from the session.
- Application layer: Hibernate `@TenantId` + repository methods scoped by user.
- Database layer: RLS `ENABLE` + `FORCE` with policies on `app.user_id`, set per transaction; app role
  `budget_app` is not the owner and has no `BYPASSRLS`; migrations run as `budget_owner` in a separate
  process. A pooled connection without the setting sees no rows. The setting is transaction-local and
  made for every transaction in `RowLevelSecurityJpaDialect` (ADR 0008).
- The audit log is append-only for the app role; the app can only read the migration history.
- Queries of the app role are cancelled after 5 s (`statement_timeout`).

## HTTP headers and Content Security Policy *(planned — Steps 0.5, 6.5)*

Served by Caddy (local), the CloudFront response headers policy (AWS) and the Ingress (Kubernetes):

```
Content-Security-Policy: default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:;
  font-src 'self'; connect-src 'self'; worker-src 'self'; manifest-src 'self'; object-src 'none';
  base-uri 'none'; form-action 'self'; frame-ancestors 'none'; upgrade-insecure-requests
Strict-Transport-Security: max-age=63072000; includeSubDomains
X-Content-Type-Options: nosniff
Referrer-Policy: no-referrer
Permissions-Policy: camera=(), microphone=(), geolocation=(), payment=(), usb=()
Cross-Origin-Opener-Policy: same-origin
Cross-Origin-Resource-Policy: same-origin
```

| Directive | Justification |
|---|---|
| `connect-src 'self'` | The SPA talks only to its own origin (API is same-origin, AD14) |
| `form-action 'self'` | Logout uses `fetch` + navigation, so no form ever posts to the IdP |
| No third-party origins | Fonts and assets are self-hosted; the IdP is reached by top-level navigation, which CSP doesn't restrict |

API responses additionally carry `Cache-Control: no-store`.

The service worker stores the files of the build, never an answer of the API, and leaves the paths of the backend to the
network. It stores `index.html` together with these headers. A header change reaches browsers that have the worker only
with a new build (ADR 0019).

## AWS security controls *(planned — Phases 5–6)*

- Identity: IAM Identity Center with MFA for humans; root user MFA-only and unused; GitHub OIDC roles for
  CI (plan role for PRs, deploy roles bound to `main`/environments); ECS task roles / EKS Pod Identity.
- Network: VPC with private subnets for RDS and the internal ALB; CloudFront VPC origin is the only path to
  the ALB; staging tasks have public IPs **without** inbound access except from the ALB security group
  (cost trade-off, ADR in Step 5.3).
- Data: RDS encrypted (KMS), `rds.force_ssl=1`, IAM database authentication for the app role, managed and
  rotated master secret for migrations; S3 buckets private with public access block.
- Edge: CloudFront TLS 1.2+, AWS WAF (managed rule groups + rate-based rule), security headers.
- Detection: CloudTrail (all regions, log validation), CloudWatch alarms → SNS, VPC Flow Logs (rejects),
  GuardDuty during its trial (then the owner decides), IAM Access Analyzer.
- Supply chain: ECR immutable tags + scan on push, deploy by digest, SBOMs.

## Secrets handling

| Environment | Mechanism |
|---|---|
| Local / CI | `.env` (git-ignored) from `.env.example` with **dev-only** values; Keycloak dev users and client secret exist only in the local realm export |
| AWS (ECS) | Secrets Manager → injected by the task **execution role** as container secrets; DB access for the app via IAM auth (no password) |
| Kubernetes (EKS) | External Secrets Operator (Pod Identity) syncing from Secrets Manager |
| GitHub | Environment secrets only for the staging/prod smoke-test users; no cloud credentials (OIDC) |

Secrets never appear in code, images, Terraform variable files, logs, traces or CI output.

## Test builds

The E2E suite runs against the same images and configuration as production, with Keycloak as IdP. No test
endpoints exist in the API; any E2E-only frontend hook is compiled only in `--mode e2e` and its absence from
the production bundle is verified in CI (TEST_PLAN §7.5: `frontend/tooling/check-dist.ts`; the images: `pnpm stack:smoke`).
