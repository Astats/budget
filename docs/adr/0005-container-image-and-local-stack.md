# 0005 — Container image and local stack

- **Status:** accepted
- **Date:** 2026-12-18
- **Step:** 0.5 Local stack with Docker Compose

## Context

AD15 asks for a multi-stage image on a minimal JRE base, non-root, read-only root filesystem, layered
jar and an AOT cache, under 250 MB, with no critical CVEs. AD14 asks for one origin (Caddy) and §6.1
for a fix to the Keycloak issuer mismatch. This machine also runs an antivirus that intercepts HTTPS.

## Options considered

| Question | Options | Choice |
|---|---|---|
| Runtime base | `eclipse-temurin:25-jre` (Ubuntu, ~270 MB) / Temurin JRE on Alpine / **distroless `cc-debian13` + a `jlink` runtime** | distroless + jlink: 43 MB base + 68 MB JRE, no shell or package manager; Trivy finds **0** vulnerabilities |
| jlink module list | `jdeps --print-module-deps` (unreliable with multi-release jars and reflection) / **fixed list** | Fixed list in the Dockerfile; the AOT training run fails the build when a module is missing (it caught `java.compiler`) |
| Healthcheck without a shell | none (orchestrator probes only) / **a tiny compiled Java class** | `HealthCheck.class` asks the readiness probe on 8081; Compose uses it, ECS and Kubernetes use their own probes |
| AOT cache training | at container start (needs a writable FS) / **in the image build** | Build: `-Dspring.context.exit=onRefresh`, no database (lazy pool, no JDBC metadata, no schema validation). Start 2.8 s instead of 5.0 s |
| Issuer mismatch | `host.docker.internal` (not on Linux CI browsers) / Caddy proxying Keycloak / **`keycloak.localhost` + network alias** | Browsers resolve `*.localhost` to loopback; the alias points the same name at the container, which listens on 8180 inside too |
| Smoke test TLS | from the host / **inside the Compose network** | Host antivirus/proxies cannot interfere, and CI behaves the same |
| Web image | **Caddy on Alpine**, non-root, file capability removed | Needs `cap_drop: ALL`; HIGH findings come from busybox/OpenSSL/Go and are fixed by base-image bumps |

## Decision

As in the table. All images are pinned by multi-arch index digest. Every container runs as non-root
with `no-new-privileges`; app, migrate and web also with `cap_drop: ALL` and a read-only root
filesystem. Postgres creates `budget_owner` (owns the database, runs Flyway) and `budget_app` (data
access through default privileges, `NOBYPASSRLS`).

**Image size:** 250 MB budget on the compressed size; see "Size budget" below.

## Consequences

- A new library that needs another JDK module fails the image build in the training run — add the
  module to the `jlink` list.
- The AOT cache is tied to the exact JRE and class path, so it is rebuilt with every image. Multi-arch
  images (`linux/arm64` for Fargate Graviton and EKS) are built by CI (Step 0.6 / Phase 5), each
  platform training its own cache.
- Caddy's local root must be trusted on the host for browsers (README); it is regenerated when the
  `caddy_data` volume is deleted.
- Two Step 0.2 bugs surfaced: the `migrate` profile failed on web-only security beans
  (`MigrateModeIT` now covers it) and `verification-metadata.xml` lacked parent POM checksums that only
  an empty Gradle cache needs (regenerated against an empty Gradle home).

## Size budget

The AOT cache adds 108 MB (uncompressed) and halves start-up (2.8 s instead of 5.0 s to ready).
With it the backend image is about 297 MB uncompressed and about 140 MB compressed; without it about
190 MB uncompressed.

**Decision (owner, 2026-12-20):** keep the AOT cache and apply the 250 MB budget to the
**compressed** image size — what a registry stores and what Fargate or a node pulls on every start,
scale-out and deploy. `pnpm stack:smoke` enforces it. The uncompressed size is recorded with every
image change in the tracker, so growth stays visible.

## Learn more

- [Spring Boot — efficient container images and AOT cache](https://docs.spring.io/spring-boot/reference/packaging/container-images/efficient-images.html)
- [JEP 514: AOT command-line ergonomics](https://openjdk.org/jeps/514) and [JEP 515: AOT method profiling](https://openjdk.org/jeps/515)
- [jlink](https://docs.oracle.com/en/java/javase/25/docs/specs/man/jlink.html) and [distroless](https://github.com/GoogleContainerTools/distroless)
- [Keycloak — configuring the hostname](https://www.keycloak.org/server/hostname)
- [Caddy — automatic HTTPS, local HTTPS](https://caddyserver.com/docs/automatic-https#local-https)
