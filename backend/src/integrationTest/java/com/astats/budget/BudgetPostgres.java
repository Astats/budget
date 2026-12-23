package com.astats.budget;

import java.io.IOException;
import java.io.UncheckedIOException;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * Postgres set up exactly like Compose: the same role script creates {@code budget_owner} (runs
 * Flyway) and {@code budget_app} (what the application uses, subject to row-level security).
 */
public final class BudgetPostgres extends PostgreSQLContainer {

    /** The one place the test Postgres image is pinned (multi-arch index digest of postgres:18). */
    public static final DockerImageName IMAGE = DockerImageName.parse(
                    "postgres:18@sha256:768da55bc59463b98ff61568830df30af8bd092a37cd58b96de65ce3ceb8b2a1")
            .asCompatibleSubstituteFor("postgres");

    public static final String OWNER = "budget_owner";
    public static final String APP = "budget_app";

    /** Throwaway container on a random local port. */
    private static final String PASSWORD = "test-only";

    public BudgetPostgres() {
        super(IMAGE);
        withEnv("BUDGET_OWNER_PASSWORD", PASSWORD);
        withEnv("BUDGET_APP_PASSWORD", PASSWORD);
        withCopyFileToContainer(
                MountableFile.forHostPath("../infra/docker/postgres/10-roles.sh", 0755),
                "/docker-entrypoint-initdb.d/10-roles.sh");
    }

    public String budgetUrl() {
        return "jdbc:postgresql://" + getHost() + ":" + getMappedPort(POSTGRESQL_PORT) + "/budget";
    }

    public JdbcConnectionDetails connectionDetails(String role) {
        return new JdbcConnectionDetails() {
            @Override
            public String getUsername() {
                return role;
            }

            @Override
            public String getPassword() {
                return PASSWORD;
            }

            @Override
            public String getJdbcUrl() {
                return budgetUrl();
            }
        };
    }

    /** For checks beyond what row-level security shows the application. */
    public int countAsSuperuser(String table, String where) {
        try {
            String sql = "SELECT count(*) FROM " + table + " WHERE " + where;
            String output = execInContainer("psql", "-U", getUsername(), "-d", "budget", "-tAc", sql)
                    .getStdout();
            return Integer.parseInt(output.trim());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** Flyway as the schema owner, like the {@code migrate} process. */
    public FluentConfiguration flyway() {
        return Flyway.configure().dataSource(budgetUrl(), OWNER, PASSWORD);
    }
}
