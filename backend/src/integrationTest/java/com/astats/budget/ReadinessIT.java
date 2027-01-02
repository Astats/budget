package com.astats.budget;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import java.time.Duration;
import java.time.Instant;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * When an instance asks for traffic (readiness) and when for a restart (liveness). With a database of its own, which
 * it breaks. That the real process does the same when it is stopped: scripts/stack-resilience.mjs.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "management.server.port=0",
            "spring.datasource.hikari.maximum-pool-size=1" // every probe gets the same connection
        })
@Import(ReadinessIT.LastMigrationMissing.class)
@ActiveProfiles("test")
@DirtiesContext // nobody else can use this database
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ReadinessIT {

    /** The new version of the app runs already, its migration doesn't. Hibernate can't see this one (a policy). */
    @TestConfiguration(proxyBeanMethods = false)
    static class LastMigrationMissing {

        @Bean
        BudgetPostgres postgres() {
            return new BudgetPostgres();
        }

        @Bean
        JdbcConnectionDetails jdbcConnectionDetails(BudgetPostgres postgres) {
            postgres.start();
            postgres.flyway().target("5").load().migrate();
            return postgres.connectionDetails(BudgetPostgres.APP);
        }
    }

    @LocalManagementPort
    int port;

    @Autowired
    BudgetPostgres postgres;

    @Autowired
    ApplicationContext context;

    @Autowired
    DataSource dataSource;

    @Test
    @Order(1)
    @DisplayName("not ready until every migration of this version has run; a schema that is newer is fine")
    void schemaVersion() {
        assertProbe("liveness", 200, "UP");
        assertProbe("readiness", 503, "DOWN");

        postgres.flyway().load().migrate();
        assertProbe("readiness", 200, "UP");
    }

    @Test
    @Order(2)
    @DisplayName("not ready while the instance shuts down, but alive")
    void refusingTraffic() {
        AvailabilityChangeEvent.publish(context, ReadinessState.REFUSING_TRAFFIC);
        assertProbe("readiness", 503, "OUT_OF_SERVICE");
        assertProbe("liveness", 200, "UP");

        AvailabilityChangeEvent.publish(context, ReadinessState.ACCEPTING_TRAFFIC);
        assertProbe("readiness", 200, "UP");
    }

    /**
     * A paused server keeps its connections and never answers, which is worse than one that refuses them. The pool gives
     * out a connection that was used within the last 500 ms without testing it, so that the probe must do it.
     */
    @Test
    @Order(3)
    @DisplayName("not ready while the database hangs, but alive: a restart wouldn't help; ready again afterwards")
    void databaseHangs() {
        var docker = postgres.getDockerClient();
        assertProbe("readiness", 200, "UP");
        docker.pauseContainerCmd(postgres.getContainerId()).exec();
        try {
            Instant start = Instant.now();
            assertProbe("readiness", 503, "DOWN");
            assertThat(Duration.between(start, Instant.now()))
                    .as("the probe's answer doesn't hang too")
                    .isLessThan(Duration.ofSeconds(8));
            assertProbe("liveness", 200, "UP");
        } finally {
            docker.unpauseContainerCmd(postgres.getContainerId()).exec();
        }
        assertProbe("readiness", 200, "UP");
    }

    @Test
    @Order(4)
    @DisplayName("waiting for the database always has an end")
    void timeouts() throws Exception {
        HikariDataSource pool = dataSource.unwrap(HikariDataSource.class);

        assertThat(pool.getConnectionTimeout()).isEqualTo(5_000);
        assertThat(pool.getValidationTimeout()).isLessThan(pool.getConnectionTimeout());
        assertThat(pool.getDataSourceProperties()).containsEntry("connectTimeout", "5");
        // Deleting an account, a restore and a commit of an import may take 60 s for one statement.
        assertThat(Integer.parseInt(pool.getDataSourceProperties().getProperty("socketTimeout")))
                .isBetween(61, 120);
        try (var connection = dataSource.getConnection();
                var statement = connection.createStatement();
                var result = statement.executeQuery("SHOW statement_timeout")) {
            result.next();
            assertThat(result.getString(1)).isEqualTo("5s");
        }
    }

    private void assertProbe(String probe, int status, String health) {
        RestTestClient.bindToServer()
                .baseUrl("http://localhost:" + port)
                .build()
                .get()
                .uri("/actuator/health/" + probe)
                .exchange()
                .expectStatus()
                .isEqualTo(status)
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo(health)
                // Nothing about the database for whoever reaches the port.
                .jsonPath("$.components")
                .doesNotExist();
    }
}
