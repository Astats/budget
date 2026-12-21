# 0006 — CI pipeline and dependency updates

- **Status:** accepted
- **Date:** 2026-12-20
- **Step:** 0.6 CI pipeline

## Context

TEST_PLAN §7.1 lists what a pull request must pass; SECURITY.md T14 (supply chain) asks for pinned
actions, scanners and reviewed dependency updates. The repository is public, so CodeQL and native
ARM64 runners are free.

## Options considered

| Question | Options | Choice |
|---|---|---|
| Scanner integration | each vendor's GitHub Action / **the scanners' own images via `docker run`** | Images pinned by digest: the same command runs locally and in CI, no third-party action gets the token, and gitleaks needs no licence key |
| Image architectures | QEMU emulation for arm64 / **native `ubuntu-24.04-arm` runner** | Native: the AOT training run under emulation would be very slow; arm64 only on `main`, amd64 on every PR |
| Image build cache | none / **BuildKit GitHub Actions cache** (`type=gha`) | Per architecture scope; Compose then starts from the loaded images (`stack:up --no-build`) |
| Gate thresholds | all findings / **fixable CRITICAL for images, fixable HIGH+CRITICAL for the repository** | Base images carry HIGH findings we can only fix by bumping them (Renovate); our own lockfiles must stay clean |
| Dependency bot | Dependabot / **Renovate** | Renovate updates digests in workflows, scripts and Java (regex manager), groups updates, waits 7 days (`minimumReleaseAge`) and runs lockfile maintenance; needs the Renovate GitHub App (🧑 owner) |
| CodeQL build | autobuild (Gradle build in CodeQL) / **`build-mode: none`** | No compilation, no Gradle/JDK setup in that workflow; Java, TypeScript and the workflows themselves (`actions`) |

## Decision

As in the table. `ci.yml` jobs: `pnpm check` (+ coverage artifacts), `image` (build, Trivy image gate,
Compose stack, `stack:smoke`), `gitleaks`, `osv-scanner`, `semgrep`, `trivy fs`. `codeql.yml`
separately, also weekly. Every action pinned by commit SHA, every image by digest; the default token
is read-only, CodeQL asks for `security-events: write` only in its job; checkouts do not keep
credentials; only `main` writes the Gradle cache.

## Consequences

- `p/spring` from BUILD_PLAN no longer exists on semgrep.dev (404); its rules are in `p/java`.
- Semgrep's Renovate rule wants `minimumReleaseAge` repeated in every `packageRules` entry. The
  top-level setting already applies to every package, and a later rule without the key does not
  reset it, so that rule is excluded in CI.
- Semgrep's pnpm rules asked for `minimumReleaseAge` ≥ 7 days, `blockExoticSubdeps` and
  `trustPolicy: no-downgrade`. The last two are on. The age stays at 1 day (explicit) until every
  locked package is older than 7 days (after 2026-12-24); until then that single rule is excluded in
  CI (tracker open question). Renovate already waits 7 days before proposing an update.
- Trivy fs flagged build-time-only Guava and Handlebars versions (plugin classpath, integration
  tests); Gradle constraints lift them (generated code is byte-for-byte unchanged).
- BuildKit on GitHub runners injects `OTEL_EXPORTER_OTLP_ENDPOINT=unix:///...` into `RUN` steps for its
  own tracing. Spring Boot maps that variable onto its OTLP exporters, and the AOT training run failed
  ("Invalid endpoint"); no Spring property overrides it. The training run now starts through a tiny
  launcher (`infra/docker/RunWithCleanEnvironment.java`) that clears the environment, in its own
  build stage, so only `app.aot` reaches the final image.
- `backend/gradlew` was committed without the executable bit (created on Windows); fixed in the index.
- Renovate's support for `gradle/verification-metadata.xml` must be confirmed on its first Gradle PR;
  if it does not update checksums, add a lockfile/metadata refresh step to those PRs.
- Branch protection (require these checks to merge) is a repository setting for the owner.

## Learn more

- [GitHub Actions — security hardening](https://docs.github.com/en/actions/security-for-github-actions/security-guides/security-hardening-for-github-actions)
- [Controlling `GITHUB_TOKEN` permissions](https://docs.github.com/en/actions/writing-workflows/choosing-what-your-workflow-does/controlling-permissions-for-github_token)
- [CodeQL — build modes](https://docs.github.com/en/code-security/code-scanning/creating-an-advanced-setup-for-code-scanning/codeql-code-scanning-for-compiled-languages)
- [Renovate — configuration options](https://docs.renovatebot.com/configuration-options/)
