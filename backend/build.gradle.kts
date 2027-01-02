import net.ltgt.gradle.errorprone.errorprone
import org.openapitools.generator.gradle.plugin.tasks.GenerateTask
import org.springframework.boot.gradle.tasks.run.BootRun

plugins {
    java
    jacoco
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.spotless)
    alias(libs.plugins.errorprone)
    alias(libs.plugins.spotbugs)
    alias(libs.plugins.openapi.generator)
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
    // The OpenAPI generator pulls versions with known vulnerabilities onto the plugin classpath
    // (Trivy fs). They only run at build time, but a clean scan keeps real findings visible.
    dependencies {
        constraints {
            classpath(libs.guava) { because("CVE-2026-102554 in older Guava") }
            classpath(libs.handlebars) { because("CVE-2026-55760 in Handlebars < 4.5.2") }
        }
    }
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
    implementation(libs.bucket4j.core)
    implementation(libs.commons.csv)
    implementation(libs.jspecify)
    runtimeOnly(libs.postgresql)
    runtimeOnly(libs.micrometer.registry.prometheus)
    runtimeOnly(libs.datasource.micrometer.spring.boot)
    annotationProcessor(libs.spring.boot.configuration.processor)

    constraints {
        // All three together: Tomcat modules must have the same version.
        listOf(libs.tomcat.embed.core, libs.tomcat.embed.el, libs.tomcat.embed.websocket).forEach {
            implementation(it) { because("CVE-2026-118028 in Tomcat < 11.0.29") }
        }
    }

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
                implementation(libs.jqwik)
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
                implementation(libs.spring.boot.micrometer.tracing.test)
                implementation(libs.opentelemetry.sdk.testing)
                implementation(libs.spring.boot.testcontainers)
                implementation(libs.spring.modulith.starter.test)
                implementation(libs.jqwik)
                implementation(libs.openapi.request.validator.core)
                implementation(libs.testcontainers.postgresql)
                implementation(libs.testcontainers.keycloak) {
                    // For its admin API and custom providers, which we don't use; both bring a large tree.
                    exclude(group = "org.keycloak")
                    exclude(group = "org.jboss.shrinkwrap")
                }
                // Only the class that a method signature of the container names, without its dependencies.
                runtimeOnly(libs.keycloak.admin.client) { isTransitive = false }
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

// The contract validator (integration tests) brings an old Guava with a known vulnerability.
dependencies {
    constraints {
        "integrationTestImplementation"(libs.guava) { because("CVE-2026-102554 in older Guava") }
    }
}

tasks.named("check") { dependsOn(testing.suites.named("integrationTest")) }

// `bootTestRun` starts the app with Testcontainers Postgres (TestBudgetApplication), no Compose needed.
tasks.named<BootRun>("bootTestRun") {
    mainClass = "com.astats.budget.TestBudgetApplication"
    classpath = sourceSets["integrationTest"].runtimeClasspath
}

// ---------------------------------------------------------------------------------------------
// Contract first (AD4): API interfaces + DTOs are generated from api/openapi.yaml into
// build/generated/openapi (never committed, never edited) and compiled with the main source set.
// Generated code lives in com.astats.api, outside the Modulith application package.
// ---------------------------------------------------------------------------------------------
val openApiSpec = layout.projectDirectory.file("../api/openapi.yaml")
val openApiOutput = layout.buildDirectory.dir("generated/openapi")

tasks.named<GenerateTask>("openApiGenerate") {
    generatorName = "spring"
    // A file: URI, not a path: the generator mis-parses paths that contain spaces ("AI projekts").
    remoteInputSpec = openApiSpec.asFile.toURI().toString()
    // ...and declare the file as an input, so editing the contract re-runs generation.
    inputs.file(openApiSpec).withPropertyName("openApiSpec").withPathSensitivity(PathSensitivity.NONE)
    outputDir = openApiOutput
    apiPackage = "com.astats.api"
    modelPackage = "com.astats.api.model"
    generateApiTests = false
    generateModelTests = false
    generateApiDocumentation = false
    generateModelDocumentation = false
    cleanupOutput = true
    // A binary answer is written while it is read (exports), not built first.
    typeMappings = mapOf("file" to "org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody")
    // The account export is written and read piece by piece too. Its parts are ordinary generated classes.
    schemaMappings =
        mapOf(
            "AccountExport" to "org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody",
            "AccountExportFile" to "org.springframework.core.io.InputStreamResource",
        )
    configOptions =
        mapOf(
            "interfaceOnly" to "true",
            "useSpringBoot4" to "true",
            "useJackson3" to "true",
            "useTags" to "true",
            "skipDefaultInterface" to "true",
            "useBeanValidation" to "true",
            // Spring MVC validates parameters itself. With @Validated on the interface, a proxy would do it
            // and throw ConstraintViolationException, which is a 500 for Spring MVC.
            "useSpringBuiltInValidation" to "true",
            "openApiNullable" to "false",
            // JSpecify @Nullable/@NullMarked (as Spring 7) instead of the deprecated org.springframework.lang.
            // Not on the generator docs page yet; found in its JavaSpring templates.
            "useJspecify" to "true",
            "documentationProvider" to "none",
            "annotationLibrary" to "none",
            // Fluent setters only: renaming a property in the contract must break the build.
            "generatedConstructorWithRequiredArgs" to "false",
            "sourceFolder" to "src/main/java",
            "configPackage" to "com.astats.api.config",
            // Reproducible output: no timestamp in @Generated.
            "hideGenerationTimestamp" to "true",
        )
}

sourceSets.main { java.srcDir(openApiOutput.map { it.dir("src/main/java") }) }
tasks.compileJava { dependsOn(tasks.named("openApiGenerate")) }

// The contract's info.version is reported as `apiVersion` by GET /api/v1/info (via build-info).
val apiVersion =
    providers.fileContents(openApiSpec).asText.map { spec ->
        Regex("""(?m)^info:\s*\n(?:\s+.*\n)*?\s+version:\s*['"]?([^'"\s]+)""").find(spec)?.groupValues?.get(1)
            ?: error("info.version not found in api/openapi.yaml")
    }

springBoot {
    buildInfo { properties { additional.put("apiVersion", apiVersion) } }
}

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
// Generated API code (com.astats.api), and the main() entry point (tests start the context directly, never main()).
val coverageExcludes = listOf("com/astats/api/**", "com/astats/budget/BudgetApplication.class")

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
        rule {
            // Domain and service code (BUILD_PLAN §5): each listed package on its own.
            element = "PACKAGE"
            includes = listOf("com.astats.budget.shared", "com.astats.budget.shared.*", "com.astats.budget.*.internal")
            limit {
                counter = "LINE"
                minimum = "0.90".toBigDecimal()
            }
            limit {
                counter = "BRANCH"
                minimum = "0.80".toBigDecimal()
            }
        }
    }
}

tasks.check { dependsOn(tasks.jacocoTestCoverageVerification, tasks.jacocoTestReport) }
