package com.astats.budget;

import static org.assertj.core.api.Assertions.assertThat;

import com.astats.budget.TestSessions.Browser;
import com.astats.budget.TestSessions.Reply;
import com.astats.budget.contract.OpenApiOperations;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * SEC-A01, the BOLA matrix: Bob uses Alice's ids in every operation that takes one. He must get the same
 * answer as for an id that doesn't exist, and Alice's data must not change.
 */
@ApiTest
class ObjectLevelAuthorizationIT {

    private static final String CATEGORIES = "/api/v1/categories/";

    /**
     * A request with ids of the victim, which appear as {@code $food}, {@code $housing} (active) and
     * {@code $deleted}; {@code $own} is a category of whoever sends it.
     */
    private record Attempt(String operation, HttpMethod method, String path, String ifMatch, String json, int status) {

        @Override
        public String toString() {
            return operation + " " + path + (json == null ? "" : " " + json);
        }
    }

    static Stream<Attempt> attempts() {
        return Stream.of(
                new Attempt("getCategory", HttpMethod.GET, "$food", null, null, 404),
                new Attempt("updateCategory", HttpMethod.PATCH, "$food", "\"0\"", "{\"name\":\"Mine now\"}", 404),
                new Attempt("deleteCategory", HttpMethod.DELETE, "$food", "\"0\"", null, 404),
                new Attempt("restoreCategory", HttpMethod.POST, "$deleted/restore", null, null, 404),
                new Attempt("reassignCategory", HttpMethod.POST, "$food/reassign", null, target("$own"), 404),
                new Attempt("reassignCategory", HttpMethod.POST, "$own/reassign", null, target("$food"), 404),
                // The answer for any list that isn't exactly the caller's own (TEST_PLAN §4.3).
                new Attempt(
                        "reorderCategories",
                        HttpMethod.PUT,
                        "order",
                        null,
                        "{\"kind\":\"expense\",\"ids\":[$all]}",
                        422));
    }

    private static String target(String id) {
        return "{\"targetId\":\"" + id + "\"}";
    }

    @Autowired
    TestSessions.Factory sessions;

    @Autowired
    TestUsers users;

    @Autowired
    JdbcClient jdbc;

    Browser alice;
    Browser bob;

    @BeforeEach
    void twoUsers() {
        alice = sessions.signInNewUser();
        bob = sessions.signInNewUser();
        users.as(
                alice.userId(),
                () -> jdbc.sql("UPDATE categories SET deleted_at = now() WHERE name = 'Shopping'")
                        .update());
        users.as(alice.userId(), () -> jdbc.sql("""
                        INSERT INTO transactions (id, user_id, kind, amount_minor, currency, category_id, date)
                        SELECT gen_random_uuid(), user_id, kind, 100, 'EUR', id, DATE '2026-01-31'
                        FROM categories WHERE name = 'Housing'""").update());
    }

    @Test
    @DisplayName("every operation of the contract that takes an id is in the matrix")
    void matrixIsComplete() {
        assertThat(attempts().map(Attempt::operation).distinct())
                .containsExactlyInAnyOrderElementsOf(OpenApiOperations.all()
                        .filter(OpenApiOperations::takesIds)
                        .map(OpenApiOperations::id)
                        .toList());
    }

    @DisplayName("Bob can't reach Alice's data")
    @ParameterizedTest(name = "{0}")
    @MethodSource("attempts")
    void otherUser(Attempt attempt) {
        String before = dataOf(alice);

        Reply reply = send(bob, attempt);

        assertThat(reply.status()).as(reply.body()).isEqualTo(attempt.status());
        assertThat(dataOf(alice)).isEqualTo(before);
    }

    /** Without this, a request that is simply wrong would look like a refused one. */
    @DisplayName("the same request works for Alice herself")
    @ParameterizedTest(name = "{0}")
    @MethodSource("attempts")
    void owner(Attempt attempt) {
        Reply reply = send(alice, attempt);

        assertThat(reply.status()).as(reply.body()).isBetween(200, 204);
    }

    private Reply send(Browser sender, Attempt attempt) {
        Map<String, String> victims = idsByName(alice);
        String json = attempt.json() == null ? null : fill(attempt.json(), sender, victims);
        return sender.send(
                attempt.method(), CATEGORIES + fill(attempt.path(), sender, victims), attempt.ifMatch(), json);
    }

    private String fill(String template, Browser sender, Map<String, String> victims) {
        List<String> all = victims.entrySet().stream()
                .filter(entry -> !entry.getKey().equals("Shopping"))
                .map(entry -> "\"" + entry.getValue() + "\"")
                .toList();
        return template.replace("$food", victims.get("Food"))
                .replace("$deleted", victims.get("Shopping"))
                .replace("$own", idsByName(sender).get("Transport"))
                .replace("$all", String.join(",", all));
    }

    private Map<String, String> idsByName(Browser user) {
        return users.as(
                user.userId(),
                () -> jdbc
                        .sql("SELECT name, id::text AS id FROM categories WHERE kind = 'expense'")
                        .query((row, number) -> Map.entry(row.getString("name"), row.getString("id")))
                        .list()
                        .stream()
                        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue)));
    }

    private String dataOf(Browser user) {
        return users.as(user.userId(), () -> jdbc.sql("""
                        SELECT (SELECT string_agg(c::text, ';' ORDER BY id) FROM categories c)
                            || (SELECT string_agg(t::text, ';' ORDER BY id) FROM transactions t)""").query(String.class).single());
    }
}
