import net.ltgt.gradle.errorprone.errorprone
import org.springframework.boot.gradle.tasks.run.BootRun

plugins {
    java
    jacoco
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.spotless)
    alias(libs.plugins.errorprone)
    alias(libs.plugins.spotbugs)
}

group = "com.astats"
version = "0.0.1-SNAPSHOT"

java {
    toolchain { languageVersion = JavaLanguageVersion.of(25) }
}

// ---------------------------------------------------------------------------------------------
// Reproducible dependencies: every configuration is locked (gradle.lockfile), and every artifact
// is checked against gradle/verification-metadata.xml. Update with:
//   ./gradlew dependencies --write-locks
//   ./gradlew --write-verification-metadata sha256 check bootJar
// ---------------------------------------------------------------------------------------------
dependencyLocking { lockAllConfigurations() }

buildscript {
    configurations.classpath { resolutionStrategy.activateDependencyLocking() }
}

dependencies {
    // Platforms (BOMs) instead of the io.spring.dependency-management plugin: Gradle-native, and
    // they apply to every configuration we add them to, including the integrationTest suite.
    implementation(platform(libs.spring.boot.bom))
    implementation(platform(libs.spring.modulith.bom))
    annotationProcessor(platform(libs.spring.boot.bom))

    implementation(libs.spring.boot.starter.webmvc)
    implementation(libs.spring.boot.starter.validation)
    implementation(libs.spring.boot.starter.data.jpa)
    implementation(libs.spring.boot.starter.security)
    implementation(libs.spring.boot.starter.security.oauth2.client)
    implementation(libs.spring.boot.starter.actuator)
    implementation(libs.spring.boot.starter.session.jdbc)
    implementation(libs.spring.boot.starter.flyway)
    implementation(libs.spring.boot.starter.opentelemetry)
    implementation(libs.flyway.database.postgresql)
    implementation(libs.spring.modulith.starter.core)
    implementation(libs.jspecify)
    runtimeOnly(libs.postgresql)
    runtimeOnly(libs.micrometer.registry.prometheus)
    annotationProcessor(libs.spring.boot.configuration.processor)

    errorprone(libs.errorprone.core)
    errorprone(libs.nullaway)
    spotbugsPlugins(libs.findsecbugs.plugin)
}

// ---------------------------------------------------------------------------------------------
// Test suites: `test` = plain unit tests (no Spring context, no Docker);
// `integrationTest` = Spring context + Testcontainers. `check` runs both.
// ---------------------------------------------------------------------------------------------
testing {
    suites {
        named<JvmTestSuite>("test") {
            useJUnitJupiter()
            dependencies {
                implementation(platform(libs.spring.boot.bom))
                implementation(platform(libs.spring.modulith.bom))
                implementation(libs.assertj.core)
                implementation(libs.mockito.core)
                implementation(libs.spring.modulith.starter.test)
            }
        }

        register<JvmTestSuite>("integrationTest") {
            useJUnitJupiter()
            dependencies {
                implementation(project())
                implementation(platform(libs.spring.boot.bom))
                implementation(platform(libs.spring.modulith.bom))
                implementation(libs.spring.boot.starter.webmvc.test)
                implementation(libs.spring.boot.starter.actuator.test)
                implementation(libs.spring.boot.starter.security.test)
                implementation(libs.spring.boot.starter.data.jpa.test)
                implementation(libs.spring.boot.micrometer.metrics.test)
                implementation(libs.spring.boot.testcontainers)
                implementation(libs.testcontainers.junit.jupiter)
                implementation(libs.testcontainers.postgresql)
                implementation(libs.spring.modulith.starter.test)
            }
            targets.all {
                testTask.configure { shouldRunAfter(tasks.test) }
            }
        }
    }
}

// The integration tests see the application's full runtime classpath (starters, driver, ...).
configurations.named("integrationTestImplementation") { extendsFrom(configurations.implementation.get()) }
configurations.named("integrationTestRuntimeOnly") { extendsFrom(configurations.runtimeOnly.get()) }

tasks.named("check") { dependsOn(testing.suites.named("integrationTest")) }

// `bootTestRun` starts the app with Testcontainers Postgres (TestBudgetApplication), no Compose needed.
tasks.named<BootRun>("bootTestRun") {
    mainClass = "com.astats.budget.TestBudgetApplication"
    classpath = sourceSets["integrationTest"].runtimeClasspath
}

springBoot { buildInfo() }

// ---------------------------------------------------------------------------------------------
// Compiler: all lint warnings are errors; Error Prone + NullAway (JSpecify mode) on main code.
// ---------------------------------------------------------------------------------------------
tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-Xlint:all,-processing", "-Werror", "-parameters"))
    options.errorprone {
        disableWarningsInGeneratedCode = true
        excludedPaths = ".*/build/generated/.*"
        option("NullAway:AnnotatedPackages", "com.astats.budget")
        option("NullAway:JSpecifyMode", "true")
        // Test code uses AssertJ/Mockito idioms NullAway can't model; Error Prone still runs there.
        if (name.lowercase().contains("test")) {
            disable("NullAway")
        } else {
            error("NullAway")
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Formatting and static analysis
// ---------------------------------------------------------------------------------------------
spotless {
    java {
        target("src/*/java/**/*.java")
        palantirJavaFormat(
            libs.versions.palantir.java.format
                .get(),
        )
        removeUnusedImports()
        formatAnnotations()
    }
    kotlinGradle {
        target("*.gradle.kts")
        ktlint()
    }
}

spotbugs {
    toolVersion = libs.versions.spotbugs
    excludeFilter = file("config/spotbugs/exclude.xml")
}

tasks.withType<com.github.spotbugs.snom.SpotBugsTask>().configureEach {
    // Bug hunting matters in production code; tests are covered by Error Prone.
    enabled = name == "spotbugsMain"
    reports.create("html") { required = true }
}

// ---------------------------------------------------------------------------------------------
// Coverage: one report over unit + integration tests, thresholds from BUILD_PLAN §5.
// ---------------------------------------------------------------------------------------------
jacoco { toolVersion = libs.versions.jacoco.get() }

val coverageExecutionData =
    files(
        layout.buildDirectory.file("jacoco/test.exec"),
        layout.buildDirectory.file("jacoco/integrationTest.exec"),
    )
// Generated API code, and the main() entry point (tests start the context directly, never main()).
val coverageExcludes = listOf("**/build/generated/**", "com/astats/budget/api/**", "com/astats/budget/BudgetApplication.class")

tasks.jacocoTestReport {
    dependsOn(tasks.test, tasks.named("integrationTest"))
    executionData.setFrom(coverageExecutionData)
    classDirectories.setFrom(
        sourceSets.main
            .get()
            .output.asFileTree
            .matching { exclude(coverageExcludes) },
    )
    reports {
        xml.required = true
        html.required = true
    }
}

tasks.jacocoTestCoverageVerification {
    dependsOn(tasks.test, tasks.named("integrationTest"))
    executionData.setFrom(coverageExecutionData)
    classDirectories.setFrom(
        sourceSets.main
            .get()
            .output.asFileTree
            .matching { exclude(coverageExcludes) },
    )
    violationRules {
        rule {
            // Whole backend. Per-module domain/service rules (>= 90 % lines, >= 80 % branches) are
            // added as those modules get code (Phase 1).
            limit {
                counter = "LINE"
                minimum = "0.80".toBigDecimal()
            }
        }
    }
}

tasks.check { dependsOn(tasks.jacocoTestCoverageVerification, tasks.jacocoTestReport) }
