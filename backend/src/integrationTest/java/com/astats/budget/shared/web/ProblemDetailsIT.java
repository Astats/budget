package com.astats.budget.shared.web;

import static com.astats.budget.contract.ContractValidator.assertIsContractProblem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import com.astats.budget.shared.ConflictException;
import com.astats.budget.shared.DateRange;
import com.astats.budget.shared.NotFoundException;
import com.astats.budget.shared.PreconditionFailedException;
import com.astats.budget.shared.PreconditionRequiredException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Problem details (AD12, TEST_PLAN §4.1, SEC-A10 partial): every error path produces a contract
 * {@code Problem} with the right status, {@code type}, {@code code} and {@code requestId}, and the
 * raw body never contains stack traces, exception class names, SQL or the client's input.
 */
@WebMvcTest(controllers = ProblemDetailsIT.ProblemTestController.class)
@Import({ProblemDetailsIT.ProblemTestController.class, ProblemWriter.class})
@WithMockUser
class ProblemDetailsIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvcTester mvc;

    @DisplayName("domain exceptions map to status and code")
    @ParameterizedTest(name = "{0} -> {1} {2}")
    @CsvSource({
        "not-found,            404, not-found",
        "conflict,             409, category-name-taken",
        "precondition-failed,  412, precondition-failed",
        "precondition-required,428, precondition-required",
    })
    void domainExceptions(String name, int status, String code) {
        MvcTestResult result =
                mvc.get().uri("/test/problems/domain/{name}", name).exchange();

        assertProblem(result, status, code);
    }

    @Test
    @DisplayName("a reversed date range is 422 date-range-reversed")
    void unprocessable() {
        MvcTestResult result = mvc.get()
                .uri("/test/problems/range?from=2026-02-01&to=2026-01-01")
                .exchange();

        assertProblem(result, 422, "date-range-reversed");
    }

    @Test
    @DisplayName("an unexpected exception is a generic 500 that leaks nothing")
    void unexpectedException() {
        MvcTestResult result = mvc.get().uri("/test/problems/crash").exchange();

        Map<String, Object> problem = assertProblem(result, 500, "internal-error");
        assertThat(problem).doesNotContainKey("detail");
    }

    @Test
    @DisplayName("Spring Security exceptions are not swallowed as 500")
    void accessDeniedPassesThrough() {
        assertThat(mvc.get().uri("/test/problems/denied")).hasStatus(HttpStatus.FORBIDDEN);
    }

    @Test
    @DisplayName("malformed JSON is 400 malformed-json without echoing the input")
    void malformedJson() {
        MvcTestResult result = postBody("{\"name\": \"SELECT_leak\", ");

        Map<String, Object> problem = assertProblem(result, 400, "malformed-json");
        assertThat(problem).doesNotContainKey("errors");
    }

    @Test
    @DisplayName("a missing body is malformed")
    void emptyBody() {
        assertProblem(postBody(""), 400, "malformed-json");
    }

    @DisplayName("other statuses get stable codes, unknown ones a generic code")
    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
        "503, service-unavailable",
        "500, internal-error",
        "406, not-acceptable",
        "418, bad-request",
        "499, bad-request"
    })
    void statusCodes(int status, String code) {
        assertProblem(mvc.get().uri("/test/problems/status/{status}", status).exchange(), status, code);
    }

    @Test
    @DisplayName("trailing content after the JSON value is malformed")
    void trailingTokens() {
        assertProblem(postBody("{\"name\":\"a\",\"amount\":1} {\"name\":\"b\"}"), 400, "malformed-json");
    }

    @Test
    @DisplayName("an unknown property is rejected (no mass assignment)")
    void unknownProperty() {
        MvcTestResult result = postBody("{\"name\":\"a\",\"amount\":1,\"userId\":\"someone-else\"}");

        assertValidationErrors(result, List.of(Map.of("field", "userId", "code", "unknown-property")));
    }

    @Test
    @DisplayName("a wrongly typed property names its JSON path")
    void typeMismatchInBody() {
        MvcTestResult result = postBody(
                "{\"name\":\"a\",\"amount\":1,\"items\":[{\"date\":\"2026-01-01\"},{\"date\":\"yesterday\"}]}");

        assertValidationErrors(result, List.of(Map.of("field", "items[1].date", "code", "invalid-type")));
    }

    @Test
    @DisplayName("bean validation failures list every field with a code")
    void beanValidation() {
        MvcTestResult result = postBody("{\"name\":\"far too long\",\"amount\":0,\"items\":[{}]}");

        assertValidationErrors(
                result,
                List.of(
                        Map.of("field", "name", "code", "invalid-size"),
                        Map.of("field", "amount", "code", "too-small"),
                        Map.of("field", "items[0].date", "code", "required")));
    }

    @Test
    @DisplayName("a valid body passes")
    void validBody() {
        assertThat(postBody("{\"name\":\"ok\",\"amount\":5}")).hasStatus(HttpStatus.NO_CONTENT);
    }

    @DisplayName("query parameter and header failures name the parameter")
    @ParameterizedTest(name = "{0} -> {1} {2}")
    @CsvSource({
        "/test/problems/params?count=abc, count, invalid-type",
        "/test/problems/params,           count, required",
        "/test/problems/params?count=0,   count, too-small",
        "/test/problems/header,           X-Test, required",
    })
    void parameterFailures(String uri, String field, String code) {
        assertValidationErrors(mvc.get().uri(uri).exchange(), List.of(Map.of("field", field, "code", code)));
    }

    @Test
    @DisplayName("a missing If-Match is 428, as AD11 promises, and not a validation error")
    void missingIfMatch() {
        assertProblem(mvc.get().uri("/test/problems/if-match").exchange(), 428, "precondition-required");
    }

    @Test
    @DisplayName("losing a race for the same version is 412")
    void optimisticLock() {
        assertProblem(mvc.get().uri("/test/problems/race").exchange(), 412, "precondition-failed");
    }

    @Test
    @DisplayName("a non-JSON body is 415")
    void unsupportedMediaType() {
        MvcTestResult result = mvc.post()
                .uri("/test/problems/body")
                .with(csrf())
                .contentType(MediaType.TEXT_PLAIN)
                .content("name=a")
                .exchange();

        assertProblem(result, 415, "unsupported-media-type");
    }

    @Test
    @DisplayName("a wrong method is 405")
    void methodNotAllowed() {
        assertProblem(mvc.delete().uri("/test/problems/crash").with(csrf()).exchange(), 405, "method-not-allowed");
    }

    @Test
    @DisplayName("an unknown path is 404 not-found")
    void unknownPath() {
        assertProblem(mvc.get().uri("/test/problems/nothing/here").exchange(), 404, "not-found");
    }

    @Test
    @DisplayName("a too large upload is 413")
    void payloadTooLarge() {
        assertProblem(mvc.get().uri("/test/problems/upload").exchange(), 413, "payload-too-large");
    }

    @Test
    @DisplayName("the request id is generated, ignores the client's, and is in the MDC")
    void requestId() {
        MvcTestResult result = mvc.get()
                .uri("/test/problems/json")
                .header(RequestIdFilter.HEADER, "forged\r\nid")
                .exchange();

        assertThat(result).hasStatusOk();
        String header = result.getResponse().getHeader(RequestIdFilter.HEADER);
        assertThat(header).matches("[0-9a-f-]{36}");
        assertThat(result).bodyJson().extractingPath("$.requestId").isEqualTo(header);
        assertThat(MDC.get(RequestIdFilter.MDC_KEY))
                .as("MDC is cleared after the request")
                .isNull();
    }

    @Test
    @DisplayName("Jackson writes LocalDate as an ISO string and longs as numbers")
    void jacksonDefaults() {
        assertThat(mvc.get().uri("/test/problems/json"))
                .hasStatusOk()
                .bodyJson()
                .isLenientlyEqualTo("{\"date\":\"2026-12-17\",\"big\":10000000000000000}");
    }

    // --- helpers ---------------------------------------------------------------------------------

    private MvcTestResult postBody(String json) {
        return mvc.post()
                .uri("/test/problems/body")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json)
                .exchange();
    }

    private void assertValidationErrors(MvcTestResult result, List<Map<String, String>> expected) {
        Map<String, Object> problem = assertProblem(result, 400, "validation-failed");
        assertThat(problem.get("errors"))
                .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.LIST)
                .containsExactlyInAnyOrderElementsOf(expected);
    }

    /** Status, media type, contract schema, type/code/requestId, and nothing leaked. */
    private static Map<String, Object> assertProblem(MvcTestResult result, int status, String code) {
        assertThat(result).hasStatus(status);
        assertThat(result.getResponse().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        String body = new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
        assertIsContractProblem(body);
        assertThat(body)
                .doesNotContainIgnoringCase("exception")
                .doesNotContain(
                        "java.",
                        "com.astats",
                        "\tat ",
                        "SELECT",
                        "password",
                        "leak",
                        "someone-else",
                        "secret",
                        "internal reason")
                .doesNotContainIgnoringCase("trace");

        @SuppressWarnings("unchecked") // reason: a JSON object always reads as a Map
        Map<String, Object> problem = JSON.readValue(body, Map.class);
        assertThat(problem)
                .containsEntry("status", status)
                .containsEntry("code", code)
                .containsEntry("type", "urn:budget:problem:" + code)
                .containsEntry("requestId", result.getResponse().getHeader(RequestIdFilter.HEADER));
        assertThat(problem.get("title")).isNotNull();
        return problem;
    }

    // --- a controller that fails in every way an API endpoint can --------------------------------

    record Item(@NotNull LocalDate date) {}

    record SampleBody(
            @NotNull @Size(max = 5) String name,
            @NotNull @Min(1) Long amount,
            List<@Valid Item> items) {}

    record JsonSample(LocalDate date, long big, String requestId) {}

    @RestController
    @RequestMapping("/test/problems")
    static class ProblemTestController {

        @GetMapping("/domain/{name}")
        void domain(@PathVariable String name) {
            switch (name) {
                case "not-found" -> throw new NotFoundException();
                case "conflict" -> throw new ConflictException("category-name-taken");
                case "precondition-failed" -> throw new PreconditionFailedException();
                case "precondition-required" -> throw new PreconditionRequiredException();
                default -> throw new IllegalArgumentException(name);
            }
        }

        @GetMapping("/range")
        DateRange range(@RequestParam LocalDate from, @RequestParam LocalDate to) {
            return DateRange.of(from, to);
        }

        @GetMapping("/crash")
        void crash() {
            throw new IllegalStateException("SELECT password FROM users WHERE id = 42; see /srv/secret.txt");
        }

        @GetMapping("/status/{status}")
        void status(@PathVariable int status) {
            throw new ResponseStatusException(HttpStatusCode.valueOf(status), "internal reason");
        }

        @GetMapping("/denied")
        void denied() {
            throw new AccessDeniedException("denied");
        }

        @GetMapping("/upload")
        void upload() {
            throw new MaxUploadSizeExceededException(64 * 1024);
        }

        @PostMapping("/body")
        ResponseEntity<Void> body(@Valid @RequestBody SampleBody body) {
            return ResponseEntity.noContent().build();
        }

        @GetMapping("/params")
        ResponseEntity<Void> params(@RequestParam @Min(1) int count) {
            return ResponseEntity.noContent().build();
        }

        @GetMapping("/header")
        ResponseEntity<Void> header(@RequestHeader("X-Test") String value) {
            return ResponseEntity.noContent().build();
        }

        @GetMapping("/if-match")
        ResponseEntity<Void> ifMatch(@RequestHeader("If-Match") String ifMatch) {
            return ResponseEntity.noContent().build();
        }

        @GetMapping("/race")
        ResponseEntity<Void> race() {
            throw new OptimisticLockingFailureException("Row was updated by another transaction");
        }

        @GetMapping("/json")
        JsonSample json() {
            return new JsonSample(
                    LocalDate.of(2026, 12, 17), 10_000_000_000_000_000L, MDC.get(RequestIdFilter.MDC_KEY));
        }
    }
}
