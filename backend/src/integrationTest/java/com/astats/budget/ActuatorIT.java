package com.astats.budget;

import org.junit.jupiter.api.Test;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.client.RestTestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "management.server.port=0")
@AutoConfigureMetrics // Boot turns metrics exporters off in tests unless asked
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
class ActuatorIT {

    @LocalServerPort
    int serverPort;

    @LocalManagementPort
    int managementPort;

    @Test
    void livenessAndReadinessAreUpOnTheManagementPort() {
        RestTestClient management = client(managementPort);

        management
                .get()
                .uri("/actuator/health/liveness")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("UP");
        management
                .get()
                .uri("/actuator/health/readiness")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("UP");
    }

    @Test
    void prometheusMetricsAreServedOnTheManagementPort() {
        client(managementPort)
                .get()
                .uri("/actuator/prometheus")
                .exchange()
                .expectStatus()
                .isOk();
    }

    @Test
    void actuatorIsNotReachableOnTheApplicationPort() {
        client(serverPort)
                .get()
                .uri("/actuator/health")
                .exchange()
                .expectStatus()
                .is4xxClientError();
    }

    @Test
    void applicationPortDeniesEverythingUntilAuthenticationExists() {
        client(serverPort)
                .get()
                .uri("/api/v1/anything")
                .exchange()
                .expectStatus()
                .is4xxClientError();
    }

    private static RestTestClient client(int port) {
        return RestTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
    }
}
