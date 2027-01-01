package com.astats.budget;

import static org.assertj.core.api.Assertions.assertThat;

import com.astats.budget.TestSessions.Browser;
import com.astats.budget.TestSessions.Reply;
import com.astats.budget.contract.OpenApiOperations;
import java.nio.charset.StandardCharsets;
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

    private static final String API = "/api/v1/";

    /**
     * A request with ids of the victim: the categories {@code $food}, {@code $housing} (active) and {@code $deleted}, the
     * transactions {@code $rent} (active) and {@code $undone} (deleted). The sender's own are {@code $own}
     * (category) and {@code $mine} (transaction). {@code $import} is an uploaded file of the victim.
     */
    private record Attempt(String operation, HttpMethod method, String path, String ifMatch, String json, int status) {

        @Override
        public String toString() {
            return operation + " " + path + (json == null ? "" : " " + json);
        }
    }

    static Stream<Attempt> attempts() {
        return Stream.of(
                new Attempt("getCategory", HttpMethod.GET, "categories/$food", null, null, 404),
                new Attempt(
                        "updateCategory",
                        HttpMethod.PATCH,
                        "categories/$food",
                        "\"0\"",
                        "{\"name\":\"Mine now\"}",
                        404),
                new Attempt("deleteCategory", HttpMethod.DELETE, "categories/$food", "\"0\"", null, 404),
                new Attempt("restoreCategory", HttpMethod.POST, "categories/$deleted/restore", null, null, 404),
                new Attempt(
                        "reassignCategory", HttpMethod.POST, "categories/$food/reassign", null, target("$own"), 404),
                new Attempt(
                        "reassignCategory", HttpMethod.POST, "categories/$own/reassign", null, target("$food"), 404),
                // The answer for any list that isn't exactly the caller's own (TEST_PLAN §4.3).
                new Attempt(
                        "reorderCategories",
                        HttpMethod.PUT,
                        "categories/order",
                        null,
                        "{\"kind\":\"expense\",\"ids\":[$all]}",
                        422),
                // An unknown category matches nothing.
                new Attempt(
                        "searchTransactions",
                        HttpMethod.POST,
                        "transactions/search",
                        null,
                        "{\"filter\":{\"categoryIds\":[\"$housing\"]}}",
                        200),
                new Attempt(
                        "exportTransactions",
                        HttpMethod.POST,
                        "exports/transactions.csv",
                        null,
                        "{\"categoryIds\":[\"$housing\"]}",
                        200),
                new Attempt("createTransaction", HttpMethod.POST, "transactions", null, transaction("$food"), 404),
                new Attempt("getTransaction", HttpMethod.GET, "transactions/$rent", null, null, 404),
                new Attempt(
                        "updateTransaction", HttpMethod.PATCH, "transactions/$rent", "\"0\"", "{\"note\":\"x\"}", 404),
                new Attempt(
                        "updateTransaction",
                        HttpMethod.PATCH,
                        "transactions/$mine",
                        "\"0\"",
                        "{\"categoryId\":\"$food\"}",
                        404),
                new Attempt("deleteTransaction", HttpMethod.DELETE, "transactions/$rent", "\"0\"", null, 404),
                new Attempt("restoreTransaction", HttpMethod.POST, "transactions/$undone/restore", null, null, 404),
                // Ids that the sender doesn't have are only names within the file.
                new Attempt(
                        "restoreAccount",
                        HttpMethod.POST,
                        "account/restore?mode=merge",
                        null,
                        export("$food", "$rent"),
                        200),
                new Attempt(
                        "restoreAccount",
                        HttpMethod.POST,
                        "account/restore?mode=replace",
                        null,
                        export("$food", "$rent"),
                        200),
                new Attempt("getImport", HttpMethod.GET, "imports/$import", null, null, 404),
                new Attempt("deleteImport", HttpMethod.DELETE, "imports/$import", null, null, 404),
                new Attempt("exportImportErrors", HttpMethod.GET, "imports/$import/errors.csv", null, null, 404),
                new Attempt(
                        "commitImport",
                        HttpMethod.POST,
                        "imports/$import/commit",
                        null,
                        "{\"skipDuplicates\":true,\"createMissingCategories\":true}",
                        404));
    }

    private static String transaction(String categoryId) {
        return """
                {"kind":"expense","amountMinor":100,"currency":"EUR","categoryId":"%s","date":"2026-01-31"}""".formatted(categoryId);
    }

    private static String export(String categoryId, String transactionId) {
        return """
                {"format":"budget-cloud-export","version":1,"exportedAt":"2026-12-31T00:00:00Z",
                 "settings":{"baseCurrency":"EUR","locale":"en","theme":"dark"},
                 "categories":[{"id":"%s","kind":"expense","name":"Mine now","color":"#112233","icon":"tag","sortOrder":0,
                  "createdAt":"2026-01-01T00:00:00Z","updatedAt":"2099-01-01T00:00:00Z"}],
                 "transactions":[{"id":"%s","kind":"expense","amountMinor":1,"currency":"EUR","categoryId":"%s",
                  "date":"2026-01-31","note":"mine now","createdAt":"2026-01-01T00:00:00Z",
                  "updatedAt":"2099-01-01T00:00:00Z"}]}""".formatted(categoryId, transactionId, categoryId);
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
        alice.upload("/api/v1/imports", "march.csv", """
                        date,kind,amount,currency,category
                        2026-03-01,expense,12.50,EUR,Pets
                        2026-03-02,expense,wrong,EUR,Pets
                        """.getBytes(StandardCharsets.UTF_8))
                .expect(201);
        for (Browser user : List.of(alice, bob)) {
            users.as(user.userId(), () -> jdbc.sql("""
                            INSERT INTO transactions
                                (id, user_id, kind, amount_minor, currency, category_id, date, note, deleted_at)
                            SELECT gen_random_uuid(), user_id, kind, 100, 'EUR', id, DATE '2026-01-31', note,
                                CASE WHEN note = 'undone' THEN now() END
                            FROM categories, (VALUES ('rent'), ('undone')) notes (note)
                            WHERE name = 'Housing'""").update());
        }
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
        assertThat(reply.body()).doesNotContain(transactionOf(alice, "rent"));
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
        return sender.send(attempt.method(), API + fill(attempt.path(), sender, victims), attempt.ifMatch(), json);
    }

    private String fill(String template, Browser sender, Map<String, String> victims) {
        List<String> all = victims.entrySet().stream()
                .filter(entry -> !entry.getKey().equals("Shopping"))
                .map(entry -> "\"" + entry.getValue() + "\"")
                .toList();
        return template.replace("$food", victims.get("Food"))
                .replace("$housing", victims.get("Housing"))
                .replace("$deleted", victims.get("Shopping"))
                .replace("$own", idsByName(sender).get("Transport"))
                .replace("$rent", transactionOf(alice, "rent"))
                .replace("$undone", transactionOf(alice, "undone"))
                .replace("$mine", transactionOf(sender, "rent"))
                .replace("$import", importOf(alice))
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

    private String transactionOf(Browser user, String note) {
        return users.as(
                user.userId(),
                () -> jdbc.sql("SELECT id::text FROM transactions WHERE note = ?")
                        .param(note)
                        .query(String.class)
                        .single());
    }

    private String importOf(Browser user) {
        return users.as(
                user.userId(),
                () -> jdbc.sql("SELECT id::text FROM import_jobs")
                        .query(String.class)
                        .single());
    }

    private String dataOf(Browser user) {
        return users.as(user.userId(), () -> jdbc.sql("""
                        SELECT (SELECT string_agg(c::text, ';' ORDER BY id) FROM categories c)
                            || (SELECT string_agg(t::text, ';' ORDER BY id) FROM transactions t)
                            || (SELECT string_agg(j::text, ';' ORDER BY id) FROM import_jobs j)
                            || (SELECT string_agg(r::text, ';' ORDER BY row_no) FROM import_rows r)""").query(String.class).single());
    }
}
