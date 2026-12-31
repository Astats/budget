package com.astats.budget;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.context.WebApplicationContext;

/**
 * The one-shot schema migration process: the {@code migrate} profile must start without a web
 * server, migrate an empty database as budget_owner, and not need any web-only beans.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        // The migrate profile reads these; the connection details bean takes precedence.
        properties = {"DB_URL=jdbc:postgresql://unused/budget", "DB_USERNAME=unused", "DB_PASSWORD=unused"})
@Import(MigrateModeIT.EmptyDatabase.class)
@ActiveProfiles({"test", "migrate"})
class MigrateModeIT {

    /** Roles and an empty database: here the application itself has to create the schema. */
    @TestConfiguration(proxyBeanMethods = false)
    static class EmptyDatabase {

        @Bean
        BudgetPostgres postgres() {
            return new BudgetPostgres();
        }

        @Bean
        JdbcConnectionDetails jdbcConnectionDetails(BudgetPostgres postgres) {
            postgres.start();
            return postgres.connectionDetails(BudgetPostgres.OWNER);
        }
    }

    @Autowired
    ApplicationContext context;

    @Autowired
    Flyway flyway;

    @Test
    @DisplayName("starts without a web server and applies every migration to an empty database")
    void migratesAnEmptyDatabase() {
        assertThat(context).isNotInstanceOf(WebApplicationContext.class);
        assertThat(context.getBeansOfType(SecurityFilterChain.class)).isEmpty();
        assertThat(Arrays.stream(flyway.info().applied()).map(MigrationInfo::getScript))
                .startsWith(
                        "V1__users_and_settings.sql",
                        "V2__categories_transactions.sql",
                        "V3__import_idempotency_audit.sql",
                        "V4__spring_session.sql",
                        "V5__rls.sql",
                        "V6__purge_expired_imports.sql");
        assertThat(flyway.info().pending()).isEmpty();
    }

    @Test
    @DisplayName("running again changes nothing, and checksums are validated")
    void isIdempotent() {
        assertThat(flyway.getConfiguration().isValidateOnMigrate()).isTrue();
        assertThat(flyway.validateWithResult().validationSuccessful).isTrue();
        assertThat(flyway.migrate().migrationsExecuted).isZero();
    }
}
