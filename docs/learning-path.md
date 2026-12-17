# Learning path

> For the owner. You already know Java; this project is designed so each phase adds a layer of
> cloud-native skills on top of that. The agent builds, explains and reviews; the 🎓 LEARN tasks are the
> ones worth doing with your own hands. Say "do it for me" to any of them if you prefer to read the result.

## How to use the agent as a tutor

- Before a step: *"Explain what Step 6.4 will teach me and which concepts I should read about first."*
- During a 🎓 task: *"Give me the goal and acceptance criteria only, no solution."* Then: *"Review my
  attempt against the DoD."*
- After a step: read its entry in [learning-journal.md](learning-journal.md) and try its "Explore further"
  question.
- Anytime: *"Draw the request path for a CSV import on AWS, from the browser to the database."*

## Phase by phase

### Phase 0 — Foundation
**You will learn:** current-generation Spring Boot 4 / Java 25 setup, Gradle Kotlin DSL with version
catalogs, JVM test suites, dependency locking and verification (supply chain), static analysis with Error
Prone + NullAway (JSpecify null safety), contract-first API design with OpenAPI 3.1, multi-stage Docker
images, Compose networking, GitHub Actions basics.
**🎓 Tasks:** `build.gradle.kts` (0.2); the first OpenAPI schemas (0.4); Dockerfile + compose file (0.5).
**Read:** Spring Boot 4 reference "Upgrading/what's new", Gradle "Version catalogs" and "JVM Test Suite
plugin", OpenAPI 3.1 specification overview, Docker "Multi-stage builds", Compose file reference.

### Phase 1 — Backend core API
**You will learn:** modular monoliths with Spring Modulith, Postgres row-level security, Hibernate
partitioned multi-tenancy (`@TenantId`), Flyway with separate owner/app roles, OAuth 2.0/OIDC from the
client side (BFF pattern, PKCE, sessions, CSRF for SPAs), Spring Session JDBC, RFC 9457 problem details,
HTTP concurrency control (ETag/If-Match/412/428), idempotency keys, JSON Merge Patch, property-based testing
(jqwik), Testcontainers.
**🎓 Tasks:** `V5__rls.sql` and its tests (1.2).
**Read:** Spring Modulith reference, PostgreSQL "Row Security Policies", Hibernate "Multitenancy",
Spring Security "OAuth2 Login" and "CSRF — Single-Page Applications", IETF "OAuth 2.0 for Browser-Based
Applications" (BFF section), RFC 9457, RFC 9110 (conditional requests), RFC 7396 (merge patch).

### Phase 2 — Frontend MVP
**You will learn:** enough modern React/TypeScript to own the SPA: TanStack Query for server state,
typed API clients generated from OpenAPI, form validation, accessibility testing, Playwright E2E.
**Read:** TanStack Query "Important defaults" and "Mutations", openapi-fetch docs, Playwright "Best
practices", WCAG 2.2 quick reference.

### Phase 3 — Data portability
**You will learn:** streaming large responses and uploads in Spring MVC without loading them into memory,
staged imports with all-or-nothing commits, file-format versioning, CSV injection defences.
**Read:** Spring MVC "Asynchronous requests / StreamingResponseBody", OWASP "CSV Injection".

### Phase 4 — Production readiness
**You will learn:** the three pillars of observability (logs, metrics, traces) with OpenTelemetry,
Prometheus and Grafana; PromQL; graceful shutdown and probes; connection pools with virtual threads; load
testing with Gatling; reading `EXPLAIN ANALYZE`; DAST with OWASP ZAP.
**🎓 Tasks:** the Grafana dashboard and two PromQL queries (4.1).
**Read:** Spring Boot "Observability" and "Structured logging", OpenTelemetry Java docs, Prometheus
"Querying basics", Gatling Java DSL docs, PostgreSQL "Using EXPLAIN".

### Phase 5 — AWS foundations
**You will learn:** how an AWS account is secured (root, IAM Identity Center, MFA), cost control (Budgets,
anomaly detection, tagging), IAM policy language and trust policies, federated CI access with GitHub OIDC,
Terraform fundamentals (providers, state, locking, modules, plan/apply discipline), VPC design (subnets,
route tables, internet gateway, security groups, endpoints, flow logs), CloudTrail and KMS.
**🎓 Tasks:** the GitHub OIDC trust policy (5.2).
**Read:** AWS Well-Architected (security and cost pillars), IAM User Guide "Policies and permissions" and
"Roles terms and concepts", GitHub "Configuring OpenID Connect in AWS", Terraform tutorials "Get started —
AWS" and "S3 backend", Amazon VPC User Guide "How Amazon VPC works".

### Phase 6 — Managed containers on AWS
**You will learn:** ECR, ECS concepts (cluster, task definition, service, task role vs execution role,
deployment circuit breaker, ECS Exec), Fargate on Graviton, load balancers and target groups, CloudFront
(behaviours, cache/origin request/response headers policies, OAC, VPC origins, functions), WAF, RDS
operations (parameter groups, IAM auth, backups, PITR, Performance Insights), Cognito user pools, Secrets
Manager, CloudWatch (logs, metrics, alarms, dashboards, Logs Insights), X-Ray / ADOT, blue/green and
rolling deployments, runbooks and restore drills.
**🎓 Tasks:** connect to RDS with an IAM token via ECS Exec (6.2); run the restore drill (6.7).
**Read:** Amazon ECS Developer Guide (task IAM roles, deployment types), Amazon CloudFront Developer Guide
(VPC origins, response headers policies), Amazon RDS "IAM database authentication" and "Point-in-time
recovery", Amazon Cognito "User pool managed login", AWS Advanced JDBC Wrapper docs.

### Phase 7 — Kubernetes
**You will learn:** Kubernetes objects you'll use daily (Deployment, Service, Ingress, ConfigMap, Secret,
Job, HPA, PDB, NetworkPolicy, ServiceAccount), probes and resource management, Pod security, Helm charting
and hooks, GitOps with Argo CD, EKS specifics (managed node groups, add-ons, access entries, Pod Identity,
AWS Load Balancer Controller, External Secrets), cluster operations (upgrades, drains, autoscaling), and
an honest ECS-vs-EKS comparison.
**🎓 Tasks:** the Deployment and Service templates (7.1).
**Read:** Kubernetes docs "Concepts" (Workloads, Services, Configuration, Security), Helm "Chart template
guide", Argo CD "Getting started" and "Sync waves", Amazon EKS User Guide and the EKS Best Practices Guide.

## Certification mapping (optional)

| Certification | Phases that cover most of it |
|---|---|
| AWS Certified Developer – Associate | 5, 6 (plus Lambda/DynamoDB/SQS self-study, which this project doesn't use) |
| AWS Certified Solutions Architect – Associate | 5, 6, 7 (networking, security, resilience, cost) |
| HashiCorp Certified: Terraform Associate | 5, 6, 7 |
| Certified Kubernetes Application Developer (CKAD) | 7 (plus timed kubectl practice) |

Check the current exam guides; names and versions change.

## Ideas after M5 (not in the plan — only with an explicit decision)

- Event-driven import: S3 pre-signed upload → SQS → worker (ECS or Lambda with SnapStart).
- Scheduled monthly summary e-mail with EventBridge Scheduler + SES.
- Shared household budgets with roles (a real multi-user authorization model).
- Native image (GraalVM) build of the API and a comparison of startup, memory and cost on Fargate.
- A second region or Aurora Serverless v2 and what it changes in cost and resilience.
