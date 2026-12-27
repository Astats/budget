package com.astats.budget.transaction.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.astats.budget.ApiTest;
import com.astats.budget.TestSessions;
import com.astats.budget.TestSessions.Browser;
import com.astats.budget.TestSessions.Reply;
import com.astats.budget.TestUsers;
import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;

/** {@code /transactions}. Isolation: ObjectLevelAuthorizationIT. Idempotency keys: IdempotencyIT. */
@ApiTest
class TransactionApiIT {

    private static final String TRANSACTIONS = "/api/v1/transactions";

    @Autowired
    TestSessions.Factory sessions;

    @Autowired
    TestUsers users;

    @Autowired
    JdbcClient jdbc;

    Browser alice;
    String food;
    String salary;

    @BeforeEach
    void signIn() {
        alice = sessions.signInNewUser();
        food = category("Food");
        salary = category("Salary");
    }

    @Test
    @DisplayName("creates a transaction and reads it back")
    void create() {
        Reply created = create("'note':'Weekly shopping'").expect(201);

        String path = created.headers().getFirst(HttpHeaders.LOCATION);
        assertThat(path).isEqualTo(TRANSACTIONS + "/" + created.text("$.id"));
        assertThat(created.headers().getETag()).isEqualTo("\"0\"");
        assertThat(created.text("$.kind")).isEqualTo("expense");
        assertThat(created.number("$.amountMinor")).isEqualTo(1250);
        assertThat(created.text("$.currency")).isEqualTo("EUR");
        assertThat(created.text("$.categoryId")).isEqualTo(food);
        assertThat(created.text("$.date")).isEqualTo("2026-01-31");
        assertThat(created.text("$.note")).isEqualTo("Weekly shopping");

        Reply read = send(HttpMethod.GET, path, null, null).expect(200);
        assertThat(read.body()).isEqualTo(created.body());
        assertThat(read.headers().getETag()).isEqualTo("\"0\"");
    }

    @Test
    @DisplayName("the note is optional, and the largest amount is exact")
    void extremes() {
        Reply created = create("'amountMinor':10000000000000").expect(201);

        assertThat(created.text("$.note")).isEmpty();
        assertThat(JsonPath.<Long>read(created.body(), "$.amountMinor")).isEqualTo(10_000_000_000_000L);
        create("'amountMinor':1").expect(201);
    }

    @DisplayName("invalid transactions are 400 and name the field")
    @ParameterizedTest(name = "{0} -> {1} {2}")
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '`',
            value = {
                "'kind':'both'                       |kind       |invalid",
                "'kind':null                         |kind       |required",
                "'amountMinor':null                  |amountMinor|required",
                "'amountMinor':0                     |amountMinor|too-small",
                "'amountMinor':-5                    |amountMinor|too-small",
                "'amountMinor':10000000000001        |amountMinor|too-large",
                "'amountMinor':12.5                  |amountMinor|invalid-type",
                "'amountMinor':'1250'                |amountMinor|invalid-type",
                "'amountMinor':''                    |amountMinor|invalid-type",
                "'amountMinor':99999999999999999999  |amountMinor|invalid-type",
                "'currency':null                     |currency   |required",
                "'currency':'eur'                    |currency   |invalid-format",
                "'currency':'EURO'                   |currency   |invalid-format",
                "'categoryId':null                   |categoryId |required",
                "'categoryId':'food'                 |categoryId |invalid-type",
                "'date':null                         |date       |required",
                "'date':''                           |date       |invalid-type",
                "'date':'31.01.2026'                 |date       |invalid-type",
                "'date':'2026-02-30'                 |date       |invalid-type",
                "'date':'2026-01-31T10:00:00Z'       |date       |invalid-type",
                "'date':20484                        |date       |invalid-type",
                "'note':null                         |note       |required",
                "'note':'a\\u0000b'                  |note       |invalid-format",
                "'id':'x'                            |id         |unknown-property",
                "'userId':'x'                        |userId     |unknown-property",
                "'version':7                         |version    |unknown-property",
                "'createdAt':'x'                     |createdAt  |unknown-property",
                "'deletedAt':'x'                     |deletedAt  |unknown-property",
            })
    void invalidTransaction(String property, String field, String code) {
        create(property).expectFieldError(field, code);

        assertThat(stored()).isEmpty();
    }

    @DisplayName("every property but the note is required")
    @ParameterizedTest
    @ValueSource(strings = {"kind", "amountMinor", "currency", "categoryId", "date"})
    void missingProperty(String property) {
        String json = json("").replaceFirst("\"" + property + "\":[^,}]+,?", "").replace(",}", "}");

        send(HttpMethod.POST, TRANSACTIONS, null, json).expectFieldError(property, "required");
    }

    @Test
    @DisplayName("values that are well-formed but break a rule are 422, an unknown category is 404")
    void brokenRules() {
        create("'currency':'ZZZ'").expectProblem(422, "unknown-currency");
        create("'currency':'XAU'").expectProblem(422, "unknown-currency");
        create("'date':'+12026-01-31'").expectProblem(422, "date-out-of-range");
        create("'date':'-0001-01-31'").expectProblem(422, "date-out-of-range");
        create("'kind':'income'").expectProblem(422, "category-kind-mismatch");
        create("'categoryId':'" + UUID.randomUUID() + "'").expectProblem(404, "category-not-found");
        deleteCategory(food).expect(204);
        create("").expectProblem(404, "category-not-found");
        assertThat(stored()).isEmpty();
    }

    @Test
    @DisplayName("a note has at most 500 characters and is stored as it is")
    void notes() {
        create("'note':'" + "x".repeat(500) + "'").expect(201);
        create("'note':'" + "x".repeat(501) + "'").expectFieldError("note", "invalid-size");
        for (String note : List.of("Öl & Gas 🛢️", "食費", "<script>alert(1)</script>", "a\\n\\tb", "%_\\\\", " x ")) {
            Reply created = create("'note':'" + note + "'").expect(201);
            assertThat(created.text("$.note"))
                    .isEqualTo(note.replace("\\n", "\n").replace("\\t", "\t").replace("\\\\", "\\"));
        }
    }

    @DisplayName("half of a surrogate pair isn't text that can be stored: an error of the client, not of the server")
    @Test
    void brokenUnicode() {
        assertThat(create("'note':'\\ud800'").status()).isLessThan(500);
    }

    @Test
    @DisplayName("a merge patch changes only what it contains")
    void patch() {
        String path = newTransaction("'note':'Lunch'");

        Reply amount = patch(path, 0, "{'amountMinor':999}").expect(200);
        assertThat(amount.headers().getETag()).isEqualTo("\"1\"");
        assertThat(amount.number("$.amountMinor")).isEqualTo(999);
        assertThat(amount.text("$.kind")).isEqualTo("expense");
        assertThat(amount.text("$.currency")).isEqualTo("EUR");
        assertThat(amount.text("$.categoryId")).isEqualTo(food);
        assertThat(amount.text("$.date")).isEqualTo("2026-01-31");

        Reply others = patch(
                        path,
                        1,
                        "{'currency':'JPY','date':'2025-12-24','categoryId':'" + category("Gifts")
                                + "','kind':'income'}")
                .expect(200);
        assertThat(others.number("$.amountMinor")).isEqualTo(999);
        assertThat(others.text("$.currency")).isEqualTo("JPY");
        assertThat(others.text("$.date")).isEqualTo("2025-12-24");
        assertThat(others.text("$.kind")).isEqualTo("income");
        assertThat(others.text("$.note")).isEqualTo("Lunch");
        assertThat(send(HttpMethod.GET, path, null, null).body()).isEqualTo(others.body());
    }

    @Test
    @DisplayName("regression: PATCH without note cleared the note")
    void patchKeepsTheNote() {
        String path = newTransaction("'note':'Lunch'");

        assertThat(patch(path, 0, "{'amountMinor':1}").expect(200).text("$.note"))
                .isEqualTo("Lunch");
        assertThat(patch(path, 1, "{}").expect(200).text("$.note")).isEqualTo("Lunch");
        assertThat(patch(path, 2, "{'note':'Dinner'}").expect(200).text("$.note"))
                .isEqualTo("Dinner");
        assertThat(patch(path, 3, "{'note':null}").expect(200).text("$.note")).isEmpty();
        assertThat(send(HttpMethod.GET, path, null, null).text("$.note")).isEmpty();
    }

    @DisplayName("invalid patches are 400 and change nothing")
    @ParameterizedTest(name = "{0} -> {1} {2}")
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '`',
            value = {
                "{'kind':null}               |kind       |required",
                "{'amountMinor':null}        |amountMinor|required",
                "{'currency':null}           |currency   |required",
                "{'categoryId':null}         |categoryId |required",
                "{'date':null}               |date       |required",
                "{'date':''}                 |date       |invalid-type",
                "{'amountMinor':0}           |amountMinor|too-small",
                "{'amountMinor':0.5}         |amountMinor|invalid-type",
                "{'currency':'eur'}          |currency   |invalid-format",
                "{'note':'a\\u0007'}         |note       |invalid-format",
                "{'id':'x'}                  |id         |unknown-property",
                "{'userId':'x'}              |userId     |unknown-property",
                "{'version':9}               |version    |unknown-property",
                "{'createdAt':'2026-01-01'}  |createdAt  |unknown-property",
                "{'deletedAt':'2026-01-01'}  |deletedAt  |unknown-property",
            })
    void invalidPatch(String json, String field, String code) {
        String path = newTransaction("'note':'Lunch'");
        List<String> before = stored();

        patch(path, 0, json).expectFieldError(field, code);

        assertThat(stored()).isEqualTo(before);
    }

    @Test
    @DisplayName("a new kind needs a category of that kind in the same patch")
    void patchKind() {
        String path = newTransaction("");

        patch(path, 0, "{'kind':'income'}").expectProblem(422, "category-kind-mismatch");
        patch(path, 0, "{'categoryId':'" + salary + "'}").expectProblem(422, "category-kind-mismatch");
        patch(path, 0, "{'categoryId':'" + UUID.randomUUID() + "'}").expectProblem(404, "category-not-found");
        patch(path, 0, "{'currency':'ZZZ'}").expectProblem(422, "unknown-currency");
        patch(path, 0, "{'kind':'income','categoryId':'" + salary + "'}").expect(200);
    }

    @DisplayName("changing or deleting needs the current version")
    @ParameterizedTest
    @ValueSource(strings = {"PATCH", "DELETE"})
    void preconditions(String method) {
        HttpMethod verb = HttpMethod.valueOf(method);
        String path = newTransaction("");
        String json = verb.equals(HttpMethod.PATCH) ? "{\"note\":\"x\"}" : null;
        List<String> before = stored();

        send(verb, path, null, json).expectProblem(428, "precondition-required");
        send(verb, path, "\"1\"", json).expectProblem(412, "precondition-failed");
        send(verb, path, "0", json).expectProblem(400, "validation-failed");
        assertThat(stored()).isEqualTo(before);
    }

    @Test
    @DisplayName("of several simultaneous changes to the same version, one succeeds and the others get 412")
    void concurrentPatches() {
        String path = newTransaction("");

        assertThat(TestSessions.simultaneously(i -> patch(path, 0, "{'amountMinor':" + (i + 1) + "}")))
                .extracting(Reply::status)
                .containsExactlyInAnyOrder(200, 412, 412, 412, 412, 412);
    }

    @Test
    @DisplayName("a deleted transaction is gone until it is restored; restoring twice changes nothing")
    void deleteAndRestore() {
        String path = newTransaction("'note':'Lunch'");
        String before = send(HttpMethod.GET, path, null, null).body();

        send(HttpMethod.DELETE, path, "\"0\"", null).expect(204);
        send(HttpMethod.GET, path, null, null).expectProblem(404, "not-found");
        patch(path, 1, "{'note':'x'}").expectProblem(404, "not-found");
        send(HttpMethod.DELETE, path, "\"1\"", null).expectProblem(404, "not-found");

        Reply restored = restore(path).expect(200);
        assertThat(restored.body()).isEqualTo(before);
        assertThat(restored.headers().getETag()).isEqualTo("\"2\"");
        assertThat(restore(path).expect(200).headers().getETag()).isEqualTo("\"2\"");
    }

    @Test
    @DisplayName("simultaneous restores all succeed, and only one changes the transaction")
    void concurrentRestores() {
        String path = newTransaction("");
        send(HttpMethod.DELETE, path, "\"0\"", null).expect(204);

        assertThat(TestSessions.simultaneously(i -> restore(path))).allSatisfy(reply -> {
            assertThat(reply.status()).as(reply.body()).isEqualTo(200);
            assertThat(reply.headers().getETag()).isEqualTo("\"2\"");
        });
    }

    @Test
    @DisplayName("a transaction can't come back into a deleted category")
    void restoreIntoDeletedCategory() {
        String path = newTransaction("");
        deleteCategory(food).expectProblem(409, "category-in-use");
        send(HttpMethod.DELETE, path, "\"0\"", null).expect(204);
        deleteCategory(food).expect(204);

        restore(path).expectProblem(409, "category-deleted");

        send(HttpMethod.POST, "/api/v1/categories/" + food + "/restore", null, null)
                .expect(200);
        restore(path).expect(200);
    }

    @Test
    @DisplayName("deleting a category while transactions are created in it never leaves one in a deleted category")
    void categoryDeletedMeanwhile() {
        for (int round = 0; round < 10; round++) {
            String id = send(
                            HttpMethod.POST,
                            "/api/v1/categories",
                            null,
                            "{\"kind\":\"expense\",\"name\":\"Round %d\",\"color\":\"#112233\",\"icon\":\"tag\"}"
                                    .formatted(round))
                    .expect(201)
                    .text("$.id");

            assertThat(TestSessions.simultaneously(
                            i -> i == 2 ? deleteCategory(id) : create("'categoryId':'" + id + "'")))
                    .extracting(Reply::status)
                    .isSubsetOf(201, 404, 204, 409);
        }
        int orphans = users.as(
                alice.userId(), () -> jdbc.sql("""
                        SELECT count(*) FROM transactions t JOIN categories c ON c.id = t.category_id
                        WHERE t.deleted_at IS NULL AND c.deleted_at IS NOT NULL""").query(Integer.class).single());
        assertThat(orphans).isZero();
    }

    @Test
    @DisplayName("an id that isn't a UUID is 400")
    void malformedId() {
        send(HttpMethod.GET, TRANSACTIONS + "/1", null, null).expectFieldError("transactionId", "invalid-type");
    }

    private Reply send(HttpMethod method, String path, String ifMatch, String json) {
        return alice.send(method, path, ifMatch, json);
    }

    /** A valid request, except for {@code property}, which replaces the default one or is added. */
    private Reply create(String property) {
        return send(HttpMethod.POST, TRANSACTIONS, null, json(property));
    }

    private String json(String property) {
        String json = "{'kind':'expense','amountMinor':1250,'currency':'EUR','categoryId':'" + food
                + "','date':'2026-01-31'}";
        if (!property.isEmpty()) {
            String name = property.substring(0, property.indexOf(':') + 1);
            json = json.contains(name)
                    ? json.replaceFirst(name + "[^,}]+", java.util.regex.Matcher.quoteReplacement(property))
                    : json.replace("}", "," + property + "}");
        }
        return json.replace('\'', '"');
    }

    private String newTransaction(String property) {
        return create(property).expect(201).headers().getFirst(HttpHeaders.LOCATION);
    }

    private Reply patch(String path, int version, String json) {
        return send(HttpMethod.PATCH, path, "\"" + version + "\"", json.replace('\'', '"'));
    }

    private Reply restore(String path) {
        return send(HttpMethod.POST, path + "/restore", null, null);
    }

    private Reply deleteCategory(String id) {
        return send(HttpMethod.DELETE, "/api/v1/categories/" + id, "\"0\"", null);
    }

    private String category(String name) {
        return send(HttpMethod.GET, "/api/v1/categories", null, null)
                .texts("$.items[?(@.name == '" + name + "')].id")
                .getFirst();
    }

    private List<String> stored() {
        return users.as(
                alice.userId(),
                () -> jdbc.sql("SELECT t::text FROM transactions t ORDER BY id")
                        .query(String.class)
                        .list());
    }
}
