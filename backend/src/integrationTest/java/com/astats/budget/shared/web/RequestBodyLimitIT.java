package com.astats.budget.shared.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.astats.budget.ApiTest;
import com.astats.budget.TestSessions;
import com.astats.budget.TestSessions.Browser;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

/** SEC-A08: request bodies over 64 KB are refused. */
@ApiTest
class RequestBodyLimitIT {

    private static final String PATH = "/api/v1/categories";
    private static final int LIMIT = 64 * 1024;

    @Autowired
    TestSessions.Factory sessions;

    Browser alice;

    @BeforeEach
    void signIn() {
        alice = sessions.signInNewUser();
    }

    @Test
    @DisplayName("a body of exactly 64 KB is fine, one byte more is 413")
    void announcedLength() {
        alice.send(HttpMethod.POST, PATH, null, category(LIMIT)).expect(201);
        alice.send(HttpMethod.POST, PATH, null, category(LIMIT + 1)).expectProblem(413, "payload-too-large");
    }

    @Test
    @DisplayName("a body that doesn't announce its length is counted while it is read")
    void chunked() throws Exception {
        assertThat(postChunked(category(LIMIT)).statusCode()).isEqualTo(201);

        HttpResponse<String> tooLong = postChunked(category(LIMIT + 1));

        assertThat(tooLong.statusCode()).as(tooLong.body()).isEqualTo(413);
        assertThat(tooLong.body()).contains("\"code\":\"payload-too-large\"");
    }

    @Test
    @DisplayName("without a session a large body is still 401")
    void anonymous() {
        sessions.anonymous()
                .send(HttpMethod.POST, PATH, null, category(LIMIT + 1))
                .expectProblem(401, "unauthenticated");
    }

    /** Valid JSON, filled up with spaces. */
    private static String category(int length) {
        String json = "{\"kind\":\"expense\",\"name\":\"Pets\",\"color\":\"#112233\",\"icon\":\"tag\"";
        return json + " ".repeat(length - json.length() - 1) + "}";
    }

    private HttpResponse<String> postChunked(String body) throws Exception {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        Browser browser = sessions.signInNewUser();
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + browser.port() + PATH))
                .header("Content-Type", "application/json")
                .header(
                        "Cookie",
                        TestSessions.SESSION_COOKIE + "=" + browser.cookie() + "; XSRF-TOKEN="
                                + TestSessions.CSRF_TOKEN)
                .header("X-XSRF-TOKEN", TestSessions.CSRF_TOKEN)
                .POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(bytes)))
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }
}
