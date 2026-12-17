# 0002 — Use Gradle platforms, JVM test suites and bootTestRun for the backend build

- **Status:** accepted
- **Date:** 2026-12-17
- **Step:** 0.2 Backend skeleton

## Context

BUILD_PLAN fixes the tools (Gradle Kotlin DSL, version catalog, locking, verification, Error Prone,
NullAway, Spotless, SpotBugs, JaCoCo, two test suites) but leaves a few build choices open: how Spring's
BOM is applied, how the second suite gets its dependencies, how `bootRun` works without Compose, and
what to do with starters whose infrastructure does not exist yet.

## Options considered

| Option | Pros | Cons |
|---|---|---|
| A. `io.spring.dependency-management` plugin | Spring's documented default | Extra plugin; Maven-style resolution that sits beside Gradle's own; harder to reason about with locking |
| B. Gradle `platform(spring-boot-dependencies)` | Gradle-native, works with locking and every suite | The BOM must be added to each suite's dependencies |
| C. `bootRun` needs Compose (Step 0.5) | No test code at runtime | The app can't start before Step 0.5 |
| D. `bootTestRun` with `TestBudgetApplication` + Testcontainers `@ServiceConnection` | Starts with only Docker running, no configuration | Uses the integration-test classpath |

## Decision

- B: Spring Boot and Spring Modulith BOMs are applied as Gradle platforms.
- The `integrationTest` suite (JVM Test Suite plugin) extends the main `implementation`/`runtimeOnly`
  configurations, so integration tests see exactly the app's classpath.
- D: `./gradlew bootTestRun` runs `TestBudgetApplication` from the `integrationTest` source set.
  Plain `bootRun` (profile `local`) is for the Compose database from Step 0.5 on.
- Temporary skeleton settings, each removed by the step that brings the real thing:
  security denies every request except Actuator on the management port, without HTTP sessions (Step 1.3);
  Spring Session cleanup job off (`cleanup-cron: "-"`, Step 1.3); OTLP metrics and trace export off
  (Step 4.1 / Phase 6); `micrometer-registry-cloudwatch2` not added yet (Phase 6, `aws` profile).
- `BudgetApplication` (only `main()`) is excluded from JaCoCo: tests start the context directly.

## Consequences

- Adding a dependency means: catalog entry → `build.gradle.kts` → `./gradlew dependencies --write-locks`
  → `./gradlew --write-verification-metadata sha256 check bootJar`. Review the diff of both files.
- Integration tests need Docker running.
- Revisit B if a Spring tool starts requiring the dependency-management plugin.

## Learn more

- [Spring Boot Gradle plugin — managing dependencies with Gradle's BOM support](https://docs.spring.io/spring-boot/gradle-plugin/managing-dependencies.html)
- [Gradle — JVM Test Suite plugin](https://docs.gradle.org/current/userguide/jvm_test_suite_plugin.html)
- [Gradle — dependency locking](https://docs.gradle.org/current/userguide/dependency_locking.html) and
  [dependency verification](https://docs.gradle.org/current/userguide/dependency_verification.html)
- [Spring Boot — Testcontainers at development time](https://docs.spring.io/spring-boot/reference/features/dev-services.html)
