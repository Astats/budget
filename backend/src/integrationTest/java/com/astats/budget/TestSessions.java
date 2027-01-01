package com.astats.budget;

import static org.assertj.core.api.Assertions.assertThat;

import com.astats.budget.account.internal.SignInService;
import com.astats.budget.account.internal.SignInService.Identity;
import com.astats.budget.account.security.SignedInUser;
import com.astats.budget.contract.ContractValidator;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.IntFunction;
import java.util.stream.IntStream;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.util.LinkedMultiValueMap;

/** Signs users in without an identity provider: does what the callback does, then stores the session. */
@TestConfiguration(proxyBeanMethods = false)
public class TestSessions {

    public static final String SESSION_COOKIE = "__Host-SESSION";
    public static final String CSRF_TOKEN = "6c1f7a0e-2f0b-4c57-9a53-0d2a5f0f3f11";

    private static final MediaType MERGE_PATCH = MediaType.valueOf("application/merge-patch+json");

    public record Reply(int status, HttpHeaders headers, String body) {

        /** The string at a JSON path, e.g. {@code $.name}. */
        public String text(String path) {
            return JsonPath.read(body, path);
        }

        public int number(String path) {
            return JsonPath.<Integer>read(body, path);
        }

        public List<String> texts(String path) {
            return JsonPath.read(body, path);
        }

        /** Fails with the body if the status is another one. */
        public Reply expect(int expected) {
            assertThat(status).as(body).isEqualTo(expected);
            return this;
        }

        public void expectProblem(int expected, String code) {
            expect(expected);
            assertThat(text("$.code")).isEqualTo(code);
        }

        public void expectFieldError(String field, String code) {
            expectProblem(400, "validation-failed");
            assertThat(texts("$.errors[?(@.field == '" + field + "')].code"))
                    .as(body)
                    .contains(code);
        }
    }

    /** Sends six requests at once, numbered from 0. */
    public static List<Reply> simultaneously(IntFunction<Reply> request) {
        List<CompletableFuture<Reply>> attempts = IntStream.range(0, 6)
                .mapToObj(i -> CompletableFuture.supplyAsync(() -> request.apply(i)))
                .toList();
        return attempts.stream().map(CompletableFuture::join).toList();
    }

    @Bean
    @Primary
    TestClock testClock() {
        return new TestClock();
    }

    @Bean
    @Lazy // the port is known only once the server runs
    Factory sessionFactory(SignInService signIn, SessionRepository<?> repository, @LocalServerPort int port) {
        return new Factory(signIn, repository, port);
    }

    /** @param cookie value of the session cookie, or empty for nobody */
    public record Browser(UUID userId, String cookie, int port) {

        /** A request with the session cookie and, as the SPA sends it, the CSRF token. */
        public RestTestClient.RequestBodySpec request(HttpMethod method, String path, Object... uriVariables) {
            return requestWithoutCsrf(method, path, uriVariables)
                    .cookie("XSRF-TOKEN", CSRF_TOKEN)
                    .header("X-XSRF-TOKEN", CSRF_TOKEN);
        }

        public RestTestClient.RequestBodySpec requestWithoutCsrf(
                HttpMethod method, String path, Object... uriVariables) {
            RestTestClient.RequestBodySpec request = RestTestClient.bindToServer()
                    .baseUrl("http://localhost:" + port)
                    .entityExchangeResultConsumer(ContractValidator::assertFollowsContract)
                    .build()
                    .method(method)
                    .uri(path, uriVariables);
            return cookie.isEmpty() ? request : request.cookie(SESSION_COOKIE, cookie);
        }

        public RestTestClient.RequestBodySpec get(String path) {
            return request(HttpMethod.GET, path);
        }

        /**
         * Sends a whole request; {@code ifMatch} and {@code json} may be null. The variables replace
         * {@code {name}} in the path, percent-encoded.
         */
        public Reply send(HttpMethod method, String path, String ifMatch, String json, Object... uriVariables) {
            RestTestClient.RequestBodySpec request = request(method, path, uriVariables);
            if (ifMatch != null) {
                request.header(HttpHeaders.IF_MATCH, ifMatch);
            }
            if (json != null) {
                request.contentType(method.equals(HttpMethod.PATCH) ? MERGE_PATCH : MediaType.APPLICATION_JSON)
                        .body(json);
            }
            var result = request.exchange().expectBody(String.class).returnResult();
            return new Reply(
                    result.getStatus().value(),
                    result.getResponseHeaders(),
                    Objects.requireNonNullElse(result.getResponseBody(), ""));
        }

        /** Sends a file as a browser does, in the field {@code file}. */
        public Reply upload(String path, String fileName, byte[] content) {
            return upload(path, fileName, MediaType.valueOf("text/csv"), content);
        }

        public Reply upload(String path, String fileName, MediaType type, byte[] content) {
            var file = new ByteArrayResource(content) {
                @Override
                public String getFilename() {
                    return fileName;
                }
            };
            var form = new LinkedMultiValueMap<String, Object>();
            var headers = new HttpHeaders();
            headers.setContentType(type);
            form.add("file", new HttpEntity<>(file, headers));
            var result = request(HttpMethod.POST, path)
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(form)
                    .exchange()
                    .expectBody(String.class)
                    .returnResult();
            return new Reply(
                    result.getStatus().value(),
                    result.getResponseHeaders(),
                    Objects.requireNonNullElse(result.getResponseBody(), ""));
        }

        /** The id in the {@code spring_session} table. */
        public String sessionId() {
            return new String(Base64.getDecoder().decode(cookie), StandardCharsets.UTF_8);
        }
    }

    public static final class Factory {

        private final SignInService signIn;
        private final SessionRepository<?> repository;
        private final int port;

        Factory(SignInService signIn, SessionRepository<?> repository, int port) {
            this.signIn = signIn;
            this.repository = repository;
            this.port = port;
        }

        public Browser signInNewUser() {
            String subject = UUID.randomUUID().toString();
            UUID userId =
                    signIn.signIn(new Identity("https://idp.test", subject, subject + "@example.test", "Test User"));
            return newSession(userId);
        }

        /** Another browser of an existing user. */
        public Browser newSession(UUID userId) {
            String id = save(repository, userId);
            String cookie = Base64.getEncoder().encodeToString(id.getBytes(StandardCharsets.UTF_8));
            return new Browser(userId, cookie, port);
        }

        public Browser anonymous() {
            return new Browser(new UUID(0, 0), "", port);
        }

        private static <S extends Session> String save(SessionRepository<S> repository, UUID userId) {
            Instant now = Instant.now();
            var token = new OidcIdToken("not-a-token", now, now.plusSeconds(300), Map.of("sub", "test"));
            var user = new SignedInUser(userId, token);
            S session = repository.createSession();
            session.setAttribute(
                    HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                    new SecurityContextImpl(new OAuth2AuthenticationToken(user, user.getAuthorities(), "keycloak")));
            repository.save(session);
            return session.getId();
        }
    }
}
