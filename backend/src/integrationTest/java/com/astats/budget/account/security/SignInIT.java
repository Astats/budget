package com.astats.budget.account.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.astats.budget.BudgetKeycloak;
import com.astats.budget.BudgetPostgres;
import com.astats.budget.TestSpans;
import com.astats.budget.TestUsers;
import com.astats.budget.TestcontainersConfiguration;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.BatchSpanProcessor;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.util.HtmlUtils;
import org.springframework.web.util.UriComponentsBuilder;

/** The real sign-in flow against Keycloak, with the realm of the local stack (TEST_PLAN §4.4, SEC-A02, A13). */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", "management.tracing.sampling.probability=1"})
@Import({TestcontainersConfiguration.class, BudgetKeycloak.Configuration.class, TestUsers.class, TestSpans.class})
@ActiveProfiles("test")
class SignInIT {

    private static final String BASE_URL = "http://localhost:5173"; // application-test.yaml
    private static final String SESSION_COOKIE = "__Host-SESSION";
    private static final Pattern FORM_ACTION = Pattern.compile("<form[^>]*\\saction=\"([^\"]+)\"");

    @LocalServerPort
    int port;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TestUsers users;

    @Autowired
    BudgetPostgres postgres;

    @Autowired
    InMemorySpanExporter spans;

    @Autowired
    BatchSpanProcessor spanProcessor;

    @Autowired
    MeterRegistry meters;

    @Test
    @DisplayName("the authorization request carries PKCE S256, state, nonce and only the scopes we need")
    void authorizationRequest() throws Exception {
        Map<String, String> query = query(new Browser().startSignIn());

        assertThat(query)
                .containsEntry("response_type", "code")
                .containsEntry("code_challenge_method", "S256")
                .containsEntry("client_id", "budget-web")
                .containsEntry("scope", "openid email profile")
                .containsEntry("redirect_uri", BASE_URL + "/login/oauth2/code/keycloak");
        assertThat(query.get("code_challenge")).hasSize(43);
        assertThat(query.get("state")).hasSizeGreaterThan(20);
        assertThat(query.get("nonce")).hasSizeGreaterThan(20);
    }

    @Test
    @DisplayName("signing in creates the user and a session with a new id and a locked-down cookie")
    void signIn() throws Exception {
        Browser browser = new Browser();
        URI callback = browser.authenticateAtKeycloak("alice");
        String sessionBefore = browser.appCookies.get(SESSION_COOKIE);

        HttpResponse<String> response = browser.app(callback);

        assertThat(response.statusCode()).isEqualTo(302);
        assertThat(location(response)).hasToString(BASE_URL + "/");
        // SEC-A02: whoever planted the old id doesn't get the signed-in session.
        assertThat(sessionBefore).isNotNull();
        assertThat(browser.appCookies.get(SESSION_COOKIE)).isNotEqualTo(sessionBefore);
        assertThat(me(sessionBefore).statusCode()).isEqualTo(401);
        String setCookie = response.headers().allValues("Set-Cookie").stream()
                .filter(cookie -> cookie.startsWith(SESSION_COOKIE + "="))
                .findFirst()
                .orElseThrow();
        assertThat(setCookie.split("; ?"))
                .contains("Path=/", "Secure", "HttpOnly", "SameSite=Lax")
                .noneMatch(attribute -> attribute.startsWith("Domain"));

        HttpResponse<String> me = me(browser.appCookies.get(SESSION_COOKIE));
        assertThat(me.statusCode()).isEqualTo(200);
        assertThat(me.body()).contains("\"displayName\":\"Alice Dev\"", "\"email\":\"alice@example.test\"");
        UUID userId = userId("alice@example.test");
        assertThat(count(userId, "categories")).isEqualTo(13);
        assertThat(count(userId, "user_settings")).isEqualTo(1);
        // Only the principal is stored: no access token, refresh token or client secret (ADR 0009).
        assertThat(jdbc.sql("""
                                SELECT attribute_name FROM spring_session_attributes a
                                JOIN spring_session s ON s.primary_id = a.session_primary_id
                                WHERE principal_name = ?""").param(userId.toString()).query(String.class).list())
                .containsOnly("SPRING_SECURITY_CONTEXT");
    }

    @Test
    @DisplayName("the trace of a sign-in shows the calls to the provider, without code or token; sign-ins are counted")
    void observed() throws Exception {
        double successes = meters.get("budget.login.success").counter().count();
        double failures = meters.get("budget.login.failure").counter().count();
        Browser browser = new Browser();
        URI callback = browser.authenticateAtKeycloak("alice");
        TestSpans.reset(spanProcessor, spans);

        browser.app(callback);

        SpanData exchange = TestSpans.await(
                spans,
                span -> span.getKind() == SpanKind.CLIENT
                        && span.toString().contains("/protocol/openid-connect/token"));
        SpanData verification = TestSpans.await(spans, span -> span.getName().equals("budget.oidc.verify-id-token"));
        assertThat(verification.getTraceId()).isEqualTo(exchange.getTraceId());
        TestSpans.await(spans, span -> span.getKind() == SpanKind.SERVER);
        assertThat(spans.getFinishedSpanItems().toString())
                .doesNotContain(query(callback).get("code"), query(callback).get("state"), "eyJ", "alice@example.test");
        assertThat(meters.get("budget.login.success").counter().count()).isEqualTo(successes + 1);

        browser.app(callback); // the code and the state were for one use
        assertThat(meters.get("budget.login.failure").counter().count()).isEqualTo(failures + 1);
    }

    @Test
    @DisplayName("signing out ends the session here and leads to Keycloak's logout, which returns to the app")
    void signOut() throws Exception {
        Browser browser = new Browser();
        browser.app(browser.authenticateAtKeycloak("bob"));
        String session = browser.appCookies.get(SESSION_COOKIE);

        HttpResponse<String> response = browser.appPost("/api/v1/auth/logout");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(me(session).statusCode()).isEqualTo(401);
        assertThat(users.as(
                        userId("bob@example.test"),
                        () -> jdbc.sql("SELECT event FROM audit_log ORDER BY id")
                                .query(String.class)
                                .list()))
                .containsExactly("LOGIN_SUCCESS", "LOGOUT");

        URI logoutUrl = URI.create(response.body().replaceAll(".*\"logoutUrl\":\"([^\"]+)\".*", "$1"));
        assertThat(query(logoutUrl))
                .containsOnlyKeys("client_id", "post_logout_redirect_uri")
                .containsEntry("post_logout_redirect_uri", BASE_URL + "/signed-out");
        HttpResponse<String> confirmation = browser.keycloak(logoutUrl, null);
        assertThat(confirmation.statusCode()).isEqualTo(200);
        Matcher sessionCode =
                Pattern.compile("name=\"session_code\" value=\"([^\"]+)\"").matcher(confirmation.body());
        assertThat(sessionCode.find()).isTrue();
        HttpResponse<String> done = browser.keycloak(
                logoutUrl.resolve(formAction(confirmation)), "confirmLogout=yes&session_code=" + sessionCode.group(1));
        assertThat(location(done)).hasToString(BASE_URL + "/signed-out");
    }

    @Test
    @DisplayName("a callback with another state is rejected and audited")
    void wrongState() throws Exception {
        Browser browser = new Browser();
        URI callback = browser.authenticateAtKeycloak("alice");
        int failuresBefore = loginFailures();

        HttpResponse<String> response = browser.app(UriComponentsBuilder.fromUri(callback)
                .replaceQueryParam("state", "forged")
                .build()
                .toUri());

        assertRejected(browser, response);
        assertThat(loginFailures()).isEqualTo(failuresBefore + 1);
    }

    /** Login CSRF: the attacker makes the victim's browser finish the attacker's sign-in. */
    @Test
    @DisplayName("a callback in a browser that didn't start the sign-in is rejected")
    void callbackInAnotherBrowser() throws Exception {
        URI callback = new Browser().authenticateAtKeycloak("alice");
        Browser victim = new Browser();
        victim.startSignIn();

        assertRejected(victim, victim.app(callback));
    }

    @Test
    @DisplayName("an unknown provider name leads back to the app")
    void unknownRegistration() throws Exception {
        Browser browser = new Browser();

        assertRejected(browser, browser.app(URI.create("/oauth2/authorization/unknown")));
    }

    private void assertRejected(Browser browser, HttpResponse<String> response) throws Exception {
        assertThat(response.statusCode()).isEqualTo(302);
        assertThat(location(response)).hasToString(BASE_URL + "/?sign-in=failed");
        assertThat(me(browser.appCookies.getOrDefault(SESSION_COOKIE, "none")).statusCode())
                .isEqualTo(401);
    }

    private HttpResponse<String> me(String sessionCookie) throws Exception {
        Browser browser = new Browser();
        browser.appCookies.put(SESSION_COOKIE, sessionCookie);
        return browser.app(URI.create("/api/v1/me"));
    }

    private UUID userId(String email) {
        return jdbc.sql("SELECT id FROM users WHERE email = ?")
                .param(email)
                .query(UUID.class)
                .single();
    }

    private int count(UUID userId, String table) {
        return users.as(
                userId,
                () -> jdbc.sql("SELECT count(*) FROM " + table)
                        .query(Integer.class)
                        .single());
    }

    /** Entries without a user are invisible to the app itself, so this reads as the superuser. */
    private int loginFailures() {
        return postgres.countAsSuperuser("audit_log", "event = 'LOGIN_FAILURE' AND user_id IS NULL");
    }

    private static URI location(HttpResponse<?> response) {
        return URI.create(response.headers().firstValue("Location").orElseThrow());
    }

    private static Map<String, String> query(URI uri) {
        return UriComponentsBuilder.fromUri(uri).build().getQueryParams().toSingleValueMap().entrySet().stream()
                .collect(Collectors.toMap(
                        Map.Entry::getKey, entry -> URLDecoder.decode(entry.getValue(), StandardCharsets.UTF_8)));
    }

    private static String formAction(HttpResponse<String> page) {
        Matcher matcher = FORM_ACTION.matcher(page.body());
        assertThat(matcher.find()).as("a form in %s", page.body()).isTrue();
        return HtmlUtils.htmlUnescape(matcher.group(1));
    }

    /**
     * A browser with cookies for the app and for Keycloak. It follows no redirect by itself, and sends
     * requests for the public URL to the port the application really listens on.
     */
    private final class Browser {

        private final HttpClient http = HttpClient.newHttpClient();
        final Map<String, String> appCookies = new HashMap<>();
        private final Map<String, String> keycloakCookies = new HashMap<>();

        URI startSignIn() throws Exception {
            HttpResponse<String> response = app(URI.create("/oauth2/authorization/keycloak"));
            assertThat(response.statusCode()).isEqualTo(302);
            return location(response);
        }

        /** Signs in on Keycloak's page; returns the callback URL without calling it. */
        URI authenticateAtKeycloak(String username) throws Exception {
            URI authorize = startSignIn();
            HttpResponse<String> form = keycloak(authorize, null);
            HttpResponse<String> response = keycloak(
                    authorize.resolve(formAction(form)),
                    "username=" + username + "&password=" + BudgetKeycloak.password(username));
            URI callback = location(response);
            assertThat(callback.toString()).startsWith(BASE_URL + "/login/oauth2/code/keycloak?");
            return callback;
        }

        HttpResponse<String> app(URI uri) throws Exception {
            return send(appRequest(uri).GET(), appCookies);
        }

        HttpResponse<String> appPost(String path) throws Exception {
            if (!appCookies.containsKey("XSRF-TOKEN")) {
                app(URI.create("/api/v1/info")); // sets the cookie, as the SPA's first request does
            }
            return send(
                    appRequest(URI.create(path))
                            .header("X-XSRF-TOKEN", appCookies.get("XSRF-TOKEN"))
                            .POST(HttpRequest.BodyPublishers.noBody()),
                    appCookies);
        }

        /** GET, or POST of a form. */
        HttpResponse<String> keycloak(URI uri, String form) throws Exception {
            HttpRequest.Builder request = HttpRequest.newBuilder(uri);
            if (form != null) {
                request.header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString(form));
            }
            return send(request, keycloakCookies);
        }

        private HttpRequest.Builder appRequest(URI uri) {
            String query = uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery();
            return HttpRequest.newBuilder(URI.create("http://localhost:" + port + uri.getRawPath() + query));
        }

        private HttpResponse<String> send(HttpRequest.Builder request, Map<String, String> cookies)
                throws IOException, InterruptedException {
            if (!cookies.isEmpty()) {
                request.header(
                        "Cookie",
                        cookies.entrySet().stream()
                                .map(cookie -> cookie.getKey() + "=" + cookie.getValue())
                                .collect(Collectors.joining("; ")));
            }
            HttpResponse<String> response = http.send(request.build(), BodyHandlers.ofString());
            List<String> received = response.headers().allValues("Set-Cookie");
            for (String cookie : received) {
                String[] pair = cookie.split(";", 2)[0].split("=", 2);
                if (pair[1].isEmpty() || cookie.contains("Max-Age=0")) {
                    cookies.remove(pair[0]);
                } else {
                    cookies.put(pair[0], pair[1]);
                }
            }
            return response;
        }
    }
}
