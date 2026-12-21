package com.astats.budget.contract;

import static com.astats.budget.contract.ContractValidator.assertMatchesContract;
import static org.assertj.core.api.Assertions.assertThat;

import com.astats.budget.TestcontainersConfiguration;
import com.atlassian.oai.validator.model.SimpleRequest;
import com.atlassian.oai.validator.model.SimpleResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.client.RestTestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
class InfoContractIT {

    @LocalServerPort
    int port;

    @Test
    void infoIsPublicAndMatchesTheContract() {
        var exchange = RestTestClient.bindToServer()
                .baseUrl("http://localhost:" + port)
                .build()
                .get()
                .uri("/api/v1/info")
                .accept(MediaType.APPLICATION_JSON)
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .contentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                .expectBody()
                .jsonPath("$.apiVersion")
                .isEqualTo("1.0.0")
                .jsonPath("$.buildVersion")
                .isNotEmpty()
                .returnResult();

        assertMatchesContract(exchange);
        // BUILD_PLAN §6.1: API responses are never cached.
        assertThat(exchange.getResponseHeaders().getCacheControl()).contains("no-store");
        // Step 1.1: every response carries a server-generated request id.
        assertThat(exchange.getResponseHeaders().getFirst("X-Request-Id")).matches("[0-9a-f-]{36}");
    }

    /** Guards the guard: the validator must reject a response the contract doesn't allow. */
    @Test
    void validatorRejectsAnUndocumentedProperty() {
        var request = SimpleRequest.Builder.get("/api/v1/info").build();
        var response = SimpleResponse.Builder.ok()
                .withContentType(MediaType.APPLICATION_JSON_VALUE)
                .withBody("{\"apiVersion\":\"1.0.0\",\"buildVersion\":\"x\",\"secret\":\"leak\"}")
                .build();

        assertThat(ContractValidator.validate(request, response).hasErrors()).isTrue();
    }

    @Test
    void validatorRejectsAnUndocumentedStatus() {
        var request = SimpleRequest.Builder.get("/api/v1/info").build();
        var response = SimpleResponse.Builder.status(500)
                .withHeader(HttpHeaders.CONTENT_TYPE, MediaType.TEXT_PLAIN_VALUE)
                .withBody("boom")
                .build();

        assertThat(ContractValidator.validate(request, response).hasErrors()).isTrue();
    }
}
