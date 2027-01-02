# Backend image (AD15). Build context: the repository root (the build needs api/openapi.yaml).
#   docker build -f infra/docker/Dockerfile -t budget-app .
# Base images are pinned by multi-arch index digest; the tag is kept for humans and for Dependabot.

# ---- 1. Build: compile, test nothing (CI does that), produce the Spring Boot jar ----------------
FROM eclipse-temurin:25.0.5.1_2-jdk-noble@sha256:0538ad255ad3893e3598b0b46f0314ae258481d483428c28f0ec3743602ac210 AS build
WORKDIR /src
# Gradle files first: this layer and the dependency download stay cached until they change.
COPY backend/gradlew backend/settings.gradle.kts backend/build.gradle.kts backend/gradle.properties backend/*.lockfile backend/
COPY backend/gradle backend/gradle
COPY backend/config backend/config
COPY api api
COPY backend/src/main backend/src/main
WORKDIR /src/backend
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew --no-daemon --console=plain bootJar \
 && cp "$(ls build/libs/*.jar | grep -v -- '-plain.jar')" /app.jar
# Split the jar into layers (dependencies change rarely, application code often): each becomes its
# own image layer, so a code change ships a few hundred KB instead of the whole jar.
RUN java -Djarmode=tools -jar /app.jar extract --layers --destination /extracted
# A JRE with only the modules the app needs (instead of a full ~200 MB JRE). Adding a library that
# needs another module fails the AOT training run below with a ClassNotFoundException.
RUN jlink --add-modules java.base,java.compiler,java.desktop,java.instrument,java.logging,java.management,java.naming,java.net.http,java.prefs,java.scripting,java.security.jgss,java.security.sasl,java.sql,java.transaction.xa,java.xml,jdk.charsets,jdk.management,jdk.naming.dns,jdk.net,jdk.unsupported,jdk.zipfs \
          --strip-debug --no-man-pages --no-header-files --compress=zip-6 \
          --output /jre
# Healthcheck for a base image without a shell or curl (see HealthCheck.java), and the launcher that
# gives the AOT training run a clean environment (see RunWithCleanEnvironment.java).
COPY infra/docker/HealthCheck.java /healthcheck/
COPY infra/docker/RunWithCleanEnvironment.java /training/
RUN javac --release 25 -d /healthcheck /healthcheck/HealthCheck.java && rm /healthcheck/HealthCheck.java \
 && javac --release 25 -d /training /training/RunWithCleanEnvironment.java \
 && rm /training/RunWithCleanEnvironment.java

# ---- 2. Runtime base: distroless (glibc + CA certificates, no shell, no package manager) --------
FROM gcr.io/distroless/cc-debian13:nonroot@sha256:147226966a55b5d45e282d5c504872f2b0abcc2ef2a3a7eba44f8e175f872bdd AS runtime
ENV JAVA_HOME=/opt/java \
    PATH=/opt/java/bin:/usr/local/bin:/usr/bin:/bin \
    LANG=C.UTF-8
COPY --from=build /jre /opt/java
WORKDIR /app
COPY --from=build /extracted/dependencies/ ./
COPY --from=build /extracted/spring-boot-loader/ ./
COPY --from=build /extracted/snapshot-dependencies/ ./
COPY --from=build /healthcheck /healthcheck
COPY --from=build /extracted/application/ ./

# ---- 3. AOT cache training (JEP 514/515) ------------------------------------------------------
# Start the context once and record which classes are loaded, linked and profiled. It needs the exact
# JRE and class path of the final image, so this stage is the runtime stage plus the launcher; only
# app.aot leaves it. No database is needed: Hibernate skips JDBC metadata and schema validation, the
# connection pool is lazy, and the context exits right after refresh. The run also proves the jlink
# module list: a missing module fails the build here, not in production. Exec form: no shell.
FROM runtime AS aot-training
COPY --from=build /training /training
USER 0
RUN ["java", "-cp", "/training", "RunWithCleanEnvironment", \
     "java", "-XX:AOTCacheOutput=/app/app.aot", \
     "-Dspring.context.exit=onRefresh", \
     "-Dspring.datasource.url=jdbc:postgresql://training.invalid/budget", \
     "-Dspring.jpa.database-platform=org.hibernate.dialect.PostgreSQLDialect", \
     "-Dspring.jpa.properties.hibernate.boot.allow_jdbc_metadata_access=false", \
     "-Dspring.jpa.hibernate.ddl-auto=none", \
     "-DPUBLIC_BASE_URL=https://training.invalid", \
     "-DOIDC_REGISTRATION_ID=training", \
     "-DOIDC_ISSUER_URI=https://training.invalid", \
     "-DOIDC_CLIENT_ID=training", \
     "-DOIDC_CLIENT_SECRET=training", \
     "-Dlogging.level.org.springframework.jdbc.support.SQLErrorCodesFactory=error", \
     "-jar", "app.jar"]

# ---- 4. Final image --------------------------------------------------------------------------
FROM runtime
COPY --from=aot-training /app/app.aot /app/app.aot
# distroless "nonroot" user; the root filesystem can be mounted read-only (only /tmp is written).
USER 65532:65532
EXPOSE 8080
# Orchestrators use their own probes (ECS health check, Kubernetes probes); this one is for Compose
# and `docker run`. It starts a small JVM, hence the relaxed interval.
HEALTHCHECK --interval=15s --timeout=5s --start-period=60s --retries=3 \
    CMD ["java", "-XX:TieredStopAtLevel=1", "-Xshare:auto", "-cp", "/healthcheck", "HealthCheck"]
# What is right everywhere (ADR 0024); how much memory to use is for the deployment to say, in JAVA_TOOL_OPTIONS.
# - Out of memory: exit, and let the orchestrator start a new one, rather than go on half broken.
# - The timeouts (ms) are for fetching the identity provider's keys, which has no setting in Spring Security.
# Exec form, so java is process 1 and gets the SIGTERM that begins the graceful shutdown.
ENTRYPOINT ["java", "-XX:AOTCache=/app/app.aot", "-XX:+ExitOnOutOfMemoryError", \
            "-Dsun.net.client.defaultConnectTimeout=2000", "-Dsun.net.client.defaultReadTimeout=5000", \
            "-jar", "app.jar"]
