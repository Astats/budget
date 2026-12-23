package com.astats.budget;

import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/** A migrated Postgres for integration tests and {@code bootTestRun}; the app uses budget_app. */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    @Bean
    BudgetPostgres postgresContainer() {
        return new BudgetPostgres();
    }

    /** Migrates before anything can ask for a connection, as the Compose {@code migrate} job does. */
    @Bean
    JdbcConnectionDetails jdbcConnectionDetails(BudgetPostgres postgres) {
        postgres.start(); // no-op when the Testcontainers support already started it
        postgres.flyway().load().migrate();
        return postgres.connectionDetails(BudgetPostgres.APP);
    }
}
