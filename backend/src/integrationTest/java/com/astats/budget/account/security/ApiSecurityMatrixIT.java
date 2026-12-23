package com.astats.budget.account.security;

import static com.astats.budget.contract.ContractValidator.assertIsContractProblem;
import static org.assertj.core.api.Assertions.assertThat;

import com.astats.budget.ApiTest;
import com.astats.budget.TestSessions;
import com.astats.budget.contract.OpenApiOperations;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;

/** SEC-A03 and SEC-A04 for every operation in the contract, so a new endpoint is covered at once. */
@ApiTest
class ApiSecurityMatrixIT {

    @Autowired
    TestSessions.Factory sessions;

    static Stream<OpenApiOperations> protectedOperations() {
        return OpenApiOperations.all().filter(operation -> !operation.isPublic());
    }

    static Stream<OpenApiOperations> unsafeOperations() {
        return OpenApiOperations.all().filter(OpenApiOperations::isUnsafe);
    }

    @Test
    @DisplayName("the contract declares the CSRF token exactly for unsafe operations")
    void contractDeclaresCsrf() {
        assertThat(OpenApiOperations.all()).isNotEmpty().allMatch(op -> op.needsCsrf() == op.isUnsafe());
    }

    @DisplayName("without a session: 401 problem, never a redirect")
    @ParameterizedTest(name = "{0}")
    @MethodSource("protectedOperations")
    void needsASession(OpenApiOperations operation) {
        var response = sessions.anonymous()
                .request(operation.method(), operation.path())
                .exchange();

        assertProblem(response, 401, "unauthenticated");
    }

    @DisplayName("with a session but without a CSRF token: 403 problem")
    @ParameterizedTest(name = "{0}")
    @MethodSource("unsafeOperations")
    void needsACsrfToken(OpenApiOperations operation) {
        var response = sessions.signInNewUser()
                .requestWithoutCsrf(operation.method(), operation.path())
                .exchange();

        assertProblem(response, 403, "invalid-csrf-token");
    }

    @DisplayName("with a CSRF header that doesn't match the cookie: 403 problem")
    @ParameterizedTest(name = "{0}")
    @MethodSource("unsafeOperations")
    void needsTheRightCsrfToken(OpenApiOperations operation) {
        var response = sessions.signInNewUser()
                .requestWithoutCsrf(operation.method(), operation.path())
                .cookie("XSRF-TOKEN", "3b7f1a52-6a0e-4b0c-8e67-000000000001")
                .header("X-XSRF-TOKEN", "3b7f1a52-6a0e-4b0c-8e67-000000000002")
                .exchange();

        assertProblem(response, 403, "invalid-csrf-token");
    }

    @Test
    @DisplayName("the CSRF cookie is readable by the SPA, Secure and SameSite")
    void csrfCookie() {
        var cookie = sessions.anonymous()
                .requestWithoutCsrf(HttpMethod.GET, "/api/v1/info")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .returnResult()
                .getResponseCookies()
                .getFirst("XSRF-TOKEN");

        assertThat(cookie.isHttpOnly()).isFalse();
        assertThat(cookie.isSecure()).isTrue();
        assertThat(cookie.getSameSite()).isEqualTo("Lax");
        assertThat(cookie.getPath()).isEqualTo("/");
    }

    @Test
    @DisplayName("an unknown path is 404 for a signed-in user and 401 for anyone else")
    void unknownPath() {
        assertProblem(sessions.signInNewUser().get("/api/v1/nothing").exchange(), 404, "not-found");
        assertProblem(sessions.anonymous().get("/api/v1/nothing").exchange(), 401, "unauthenticated");
        assertProblem(sessions.anonymous().get("/login").exchange(), 401, "unauthenticated");
    }

    @Test
    @DisplayName("while the identity provider is down, sign-in leads back to the app with a message")
    void providerIsDown() {
        sessions.anonymous() // application-test.yaml names a provider that doesn't exist
                .get("/oauth2/authorization/keycloak")
                .exchange()
                .expectStatus()
                .isFound()
                .expectHeader()
                .location("http://localhost:5173/?sign-in=failed");
    }

    @Test
    @DisplayName("a request the HTTP firewall rejects is a problem too")
    void rejectedByTheFirewall() {
        assertProblem(sessions.anonymous().get("/api/v1/info;x=1").exchange(), 400, "bad-request");
    }

    private static void assertProblem(RestTestClient.ResponseSpec response, int status, String code) {
        var result = response.expectStatus()
                .isEqualTo(status)
                .expectHeader()
                .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectHeader()
                .valueEquals("X-Content-Type-Options", "nosniff")
                .expectBody(String.class)
                .returnResult();
        assertThat(result.getResponseBody()).contains("\"code\":\"" + code + "\"", "\"requestId\":\"");
        assertIsContractProblem(result.getResponseBody());
        HttpHeaders headers = result.getResponseHeaders();
        assertThat(headers.getCacheControl()).contains("no-store");
        assertThat(headers.getLocation()).isNull();
        assertThat(headers.getOrEmpty(HttpHeaders.SET_COOKIE)).noneMatch(cookie -> cookie.contains("SESSION"));
    }
}
