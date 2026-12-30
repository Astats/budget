package com.astats.budget.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.atlassian.oai.validator.OpenApiInteractionValidator;
import com.atlassian.oai.validator.model.Request;
import com.atlassian.oai.validator.model.SimpleRequest;
import com.atlassian.oai.validator.model.SimpleResponse;
import com.atlassian.oai.validator.report.ValidationReport;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

/**
 * Validates real HTTP exchanges against api/openapi.yaml (TEST_PLAN §3.1): an undocumented status
 * code, header, property or type fails the test, so implementation and contract can't drift apart.
 */
public final class ContractValidator {

    /** Relative to the backend project directory, which Gradle uses as the test working directory. */
    static final Path SPEC =
            Path.of("..", "api", "openapi.yaml").toAbsolutePath().normalize();

    private static final OpenApiInteractionValidator VALIDATOR = OpenApiInteractionValidator.createForSpecificationUrl(
                    SPEC.toUri().toString())
            .build();

    private ContractValidator() {}

    /** Asserts that request and response of the exchange both match the contract. */
    public static void assertMatchesContract(EntityExchangeResult<?> exchange) {
        ValidationReport report = validate(exchange);
        assertThat(report.getMessages())
                .as("contract violations for %s %s", exchange.getMethod(), exchange.getUrl())
                .isEmpty();
    }

    /** For requests that break the contract on purpose: only the response has to match it. */
    public static void assertResponseMatchesContract(EntityExchangeResult<?> exchange) {
        Request.Method method = Request.Method.valueOf(exchange.getMethod().name());
        ValidationReport report =
                VALIDATOR.validateResponse(exchange.getUrl().getRawPath(), method, toResponse(exchange));
        assertThat(report.getMessages())
                .as("contract violations in the response to %s %s", exchange.getMethod(), exchange.getUrl())
                .isEmpty();
    }

    /**
     * The check every exchange of an API test gets: a successful one must match the contract as a whole. An
     * error needs only a documented response, because tests send bad requests on purpose. Errors for
     * paths and methods the contract doesn't have (404, 405) can't be checked against it.
     */
    public static void assertFollowsContract(EntityExchangeResult<?> exchange) {
        if (exchange.getStatus().is2xxSuccessful()) {
            assertMatchesContract(exchange);
        } else if (OpenApiOperations.all().anyMatch(operation -> operation.matches(exchange))) {
            assertResponseMatchesContract(exchange);
        }
    }

    /**
     * Asserts that {@code body} is a valid {@code Problem} (schema {@code components.schemas.Problem}),
     * by validating it as the documented problem response {@code 429} of {@code GET /api/v1/info}.
     */
    public static void assertIsContractProblem(String body) {
        var request = SimpleRequest.Builder.get("/api/v1/info").build();
        var response = SimpleResponse.Builder.status(429)
                .withContentType("application/problem+json")
                .withBody(body)
                .build();
        assertThat(validate(request, response).getMessages())
                .as("Problem schema violations in %s", body)
                .isEmpty();
    }

    static ValidationReport validate(EntityExchangeResult<?> exchange) {
        return VALIDATOR.validate(toRequest(exchange), toResponse(exchange));
    }

    static ValidationReport validate(Request request, SimpleResponse response) {
        return VALIDATOR.validate(request, response);
    }

    private static Request toRequest(EntityExchangeResult<?> exchange) {
        var builder = new SimpleRequest.Builder(
                exchange.getMethod().name(), exchange.getUrl().getRawPath());
        UriComponentsBuilder.fromUri(exchange.getUrl())
                .build()
                .getQueryParams()
                .forEach((name, values) -> builder.withQueryParam(
                        name,
                        values.stream()
                                .map(value -> UriUtils.decode(value, StandardCharsets.UTF_8))
                                .toList()));
        copyHeaders(exchange.getRequestHeaders(), builder::withHeader);
        byte[] body = exchange.getRequestBodyContent();
        if (body != null && body.length > 0) {
            builder.withBody(body);
        }
        return builder.build();
    }

    private static SimpleResponse toResponse(EntityExchangeResult<?> exchange) {
        var builder = SimpleResponse.Builder.status(exchange.getStatus().value());
        copyHeaders(exchange.getResponseHeaders(), builder::withHeader);
        byte[] body = exchange.getResponseBodyContent();
        if (body != null && body.length > 0) {
            builder.withBody(body);
        }
        return builder.build();
    }

    private interface HeaderSink {
        void add(String name, java.util.List<String> values);
    }

    private static void copyHeaders(HttpHeaders headers, HeaderSink sink) {
        headers.forEach(sink::add);
    }
}
