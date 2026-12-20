package com.astats.budget;

import static org.assertj.core.api.Assertions.assertThat;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.context.WebApplicationContext;

/**
 * The one-shot schema migration process: the {@code migrate} profile must start without a web
 * server, run Flyway, and not need any web-only beans (regression: it once failed on HttpSecurity).
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        // The migrate profile reads these; the Testcontainers connection details take precedence.
        properties = {"DB_URL=jdbc:postgresql://unused/budget", "DB_USERNAME=unused", "DB_PASSWORD=unused"})
@Import(TestcontainersConfiguration.class)
@ActiveProfiles({"test", "migrate"})
class MigrateModeIT {

    @Autowired
    ApplicationContext context;

    @Test
    void startsWithoutAWebServerAndRunsFlyway() {
        assertThat(context).isNotInstanceOf(WebApplicationContext.class);
        assertThat(context.getBean(Flyway.class).info().current()).isNull(); // no migrations yet
        assertThat(context.getBeansOfType(SecurityFilterChain.class)).isEmpty();
    }
}
