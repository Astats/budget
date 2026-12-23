package com.astats.budget.account.web;

import static com.astats.budget.contract.ContractValidator.assertMatchesContract;
import static com.astats.budget.contract.ContractValidator.assertResponseMatchesContract;
import static org.assertj.core.api.Assertions.assertThat;

import com.astats.budget.ApiTest;
import com.astats.budget.TestSessions;
import com.astats.budget.TestSessions.Browser;
import com.astats.budget.TestUsers;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.EntityExchangeResult;

/** {@code /me}, {@code /settings} and {@code DELETE /account}. */
@ApiTest
class AccountApiIT {

    private static final String SETTINGS = "/api/v1/settings";
    private static final String VALID = """
            {"baseCurrency":"SEK","locale":"sv-SE","theme":"dark"}""";

    @Autowired
    TestSessions.Factory sessions;

    @Autowired
    TestUsers users;

    @Autowired
    JdbcClient jdbc;

    Browser alice;

    @BeforeEach
    void signIn() {
        alice = sessions.signInNewUser();
    }

    @Test
    @DisplayName("GET /me returns the signed-in user")
    void me() {
        var exchange = alice.get("/api/v1/me")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.id")
                .isEqualTo(alice.userId().toString())
                .jsonPath("$.displayName")
                .isEqualTo("Test User")
                .jsonPath("$.email")
                .isNotEmpty()
                .returnResult();

        assertMatchesContract(exchange);
        assertThat(exchange.getResponseHeaders().getCacheControl()).contains("no-store");
    }

    @Test
    @DisplayName("a name or e-mail address the provider doesn't confirm is absent, not null")
    void meWithoutOptionalFields() {
        Browser nameless = sessions.newSession(users.create());

        var exchange = nameless.get("/api/v1/me")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .returnResult();

        assertMatchesContract(exchange);
        assertThat(body(exchange)).doesNotContain("email", "displayName");
    }

    @Test
    @DisplayName("a new user has default settings, which can be replaced")
    void replaceSettings() {
        var defaults = getSettings(alice);
        assertMatchesContract(defaults);
        assertThat(defaults.getResponseHeaders().getETag()).isEqualTo("\"0\"");
        assertThat(body(defaults)).isEqualTo("""
                {"baseCurrency":"EUR","locale":"en","theme":"system"}""");

        var replaced = putSettings(alice, "\"0\"", VALID);
        assertMatchesContract(replaced);
        assertThat(replaced.getStatus().value()).isEqualTo(200);
        assertThat(replaced.getResponseHeaders().getETag()).isEqualTo("\"1\"");

        var current = getSettings(alice);
        assertThat(body(current)).isEqualTo(VALID).isEqualTo(body(replaced));
        assertThat(current.getResponseHeaders().getETag()).isEqualTo("\"1\"");
    }

    @Test
    @DisplayName("settings belong to one user")
    void settingsAreIsolated() {
        Browser bob = sessions.signInNewUser();

        putSettings(alice, "\"0\"", VALID);

        assertThat(body(getSettings(bob))).contains("EUR");
    }

    @Test
    @DisplayName("without If-Match: 428")
    void missingIfMatch() {
        var exchange = alice.request(HttpMethod.PUT, SETTINGS)
                .contentType(MediaType.APPLICATION_JSON)
                .body(VALID)
                .exchange()
                .expectBody()
                .returnResult();

        assertProblem(exchange, 428, "precondition-required");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"7\"", "\"99999999999999999999\""})
    @DisplayName("with a stale If-Match: 412, and nothing changes")
    void staleIfMatch(String ifMatch) {
        assertProblem(putSettings(alice, ifMatch, VALID), 412, "precondition-failed");
        assertThat(body(getSettings(alice))).contains("EUR");
    }

    @Test
    @DisplayName("of several simultaneous changes to the same version, one succeeds and the others get 412")
    void concurrentChanges() {
        List<CompletableFuture<Integer>> attempts = IntStream.range(0, 6)
                .mapToObj(i -> CompletableFuture.supplyAsync(
                        () -> putSettings(alice, "\"0\"", VALID).getStatus().value()))
                .toList();

        assertThat(attempts.stream().map(CompletableFuture::join))
                .containsExactlyInAnyOrder(200, 412, 412, 412, 412, 412);
    }

    @DisplayName("invalid settings are 400 and name the field")
    @ParameterizedTest(name = "{0} -> {1} {2}")
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '`',
            value = {
                "{'baseCurrency':'eur','locale':'en','theme':'dark'}                |baseCurrency|invalid-format",
                "{'locale':'en','theme':'dark'}                                     |baseCurrency|required",
                "{'baseCurrency':'EUR','locale':'english','theme':'dark'}           |locale      |invalid-format",
                "{'baseCurrency':'EUR','locale':'en','theme':'neon'}                |theme       |invalid",
                "{'baseCurrency':'EUR','locale':'en'}                               |theme       |required",
                "{'baseCurrency':'EUR','locale':'en','theme':'dark','version':5}    |version     |unknown-property",
                "{'baseCurrency':'EUR','locale':'en','theme':'dark','userId':'x'}   |userId      |unknown-property",
            })
    void invalidSettings(String json, String field, String code) {
        var exchange = putSettings(alice, "\"0\"", json.replace('\'', '"'));

        assertProblem(exchange, 400, "validation-failed");
        assertThat(body(exchange)).contains("\"field\":\"" + field + "\"").contains("\"code\":\"" + code + "\"");
        assertThat(getSettings(alice).getResponseHeaders().getETag()).isEqualTo("\"0\"");
    }

    @Test
    @DisplayName("a badly formed If-Match is 400")
    void malformedIfMatch() {
        assertProblem(putSettings(alice, "0", VALID), 400, "validation-failed");
    }

    @Test
    @DisplayName("a well-formed code that isn't a currency is 422")
    void unknownCurrency() {
        assertProblem(putSettings(alice, "\"0\"", VALID.replace("SEK", "ZZZ")), 422, "unknown-currency");
    }

    @Test
    @DisplayName("only JSON is accepted")
    void otherContentType() {
        var exchange = alice.request(HttpMethod.PUT, SETTINGS)
                .header(HttpHeaders.IF_MATCH, "\"0\"")
                .contentType(MediaType.TEXT_PLAIN)
                .body(VALID)
                .exchange()
                .expectBody()
                .returnResult();

        assertProblem(exchange, 415, "unsupported-media-type");
    }

    @Test
    @DisplayName("deleting the account needs the confirmation")
    void deleteWithoutConfirmation() {
        var exchange = deleteAccount(alice, "{\"confirm\":\"yes\"}");

        assertProblem(exchange, 400, "validation-failed");
        alice.get("/api/v1/me").exchange().expectStatus().isOk();
    }

    @Test
    @DisplayName("deleting the account removes all data and sessions of that user, and only of that user")
    void deleteAccount() {
        Browser alicesPhone = sessions.newSession(alice.userId());
        Browser bob = sessions.signInNewUser();
        addTransaction(alice.userId());
        addTransaction(bob.userId());

        var exchange = deleteAccount(alice, "{\"confirm\":\"DELETE\"}");

        assertMatchesContract(exchange);
        assertThat(exchange.getStatus().value()).isEqualTo(204);
        assertThat(exchange.getResponseCookies()
                        .getFirst(TestSessions.SESSION_COOKIE)
                        .getMaxAge())
                .isZero();
        alice.get("/api/v1/me").exchange().expectStatus().isUnauthorized();
        alicesPhone.get("/api/v1/me").exchange().expectStatus().isUnauthorized();
        assertThat(rowsOf(alice.userId())).isEqualTo("0 users, 0 settings, 0 categories, 0 transactions");

        bob.get("/api/v1/me").exchange().expectStatus().isOk();
        assertThat(rowsOf(bob.userId())).isEqualTo("1 users, 1 settings, 13 categories, 1 transactions");
    }

    private static EntityExchangeResult<byte[]> getSettings(Browser browser) {
        return browser.get(SETTINGS).exchange().expectBody().returnResult();
    }

    private static EntityExchangeResult<byte[]> putSettings(Browser browser, String ifMatch, String json) {
        return browser.request(HttpMethod.PUT, SETTINGS)
                .header(HttpHeaders.IF_MATCH, ifMatch)
                .contentType(MediaType.APPLICATION_JSON)
                .body(json)
                .exchange()
                .expectBody()
                .returnResult();
    }

    private static EntityExchangeResult<byte[]> deleteAccount(Browser browser, String json) {
        return browser.request(HttpMethod.DELETE, "/api/v1/account")
                .contentType(MediaType.APPLICATION_JSON)
                .body(json)
                .exchange()
                .expectBody()
                .returnResult();
    }

    private static void assertProblem(EntityExchangeResult<byte[]> exchange, int status, String code) {
        assertThat(exchange.getStatus().value()).as(body(exchange)).isEqualTo(status);
        assertThat(body(exchange)).contains("\"code\":\"" + code + "\"");
        assertResponseMatchesContract(exchange);
    }

    private static String body(EntityExchangeResult<byte[]> exchange) {
        byte[] content = exchange.getResponseBodyContent();
        return content == null ? "" : new String(content, StandardCharsets.UTF_8);
    }

    private void addTransaction(UUID userId) {
        users.as(userId, () -> jdbc.sql("""
                        INSERT INTO transactions (id, user_id, kind, amount_minor, currency, category_id, date)
                        SELECT gen_random_uuid(), user_id, kind, 100, 'EUR', id, DATE '2026-01-31'
                        FROM categories WHERE name = 'Food'""").update());
    }

    private String rowsOf(UUID userId) {
        return users.as(
                userId,
                () -> jdbc.sql("""
                        SELECT (SELECT count(*) FROM users WHERE id = :id) || ' users, '
                            || (SELECT count(*) FROM user_settings) || ' settings, '
                            || (SELECT count(*) FROM categories) || ' categories, '
                            || (SELECT count(*) FROM transactions) || ' transactions'""").param("id", userId).query(String.class).single());
    }
}
