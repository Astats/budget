package com.astats.budget.category.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.astats.budget.ApiTest;
import com.astats.budget.TestSessions;
import com.astats.budget.TestSessions.Browser;
import com.astats.budget.TestSessions.Reply;
import com.astats.budget.TestUsers;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.IntFunction;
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
import org.springframework.jdbc.core.simple.JdbcClient;

/** {@code /categories}, starting from the 13 default categories. Isolation: ObjectLevelAuthorizationIT. */
@ApiTest
class CategoryApiIT {

    private static final String CATEGORIES = "/api/v1/categories";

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
    @DisplayName("lists categories by kind, then in the user's order")
    void list() {
        assertThat(names())
                .containsExactly(
                        "Housing",
                        "Food",
                        "Transport",
                        "Utilities",
                        "Health",
                        "Entertainment",
                        "Shopping",
                        "Other",
                        "Salary",
                        "Freelance",
                        "Gifts",
                        "Interest",
                        "Other");
    }

    @Test
    @DisplayName("creates a category at the end of its kind, and reads it back")
    void create() {
        Reply created = create("Pets", "expense").expect(201);

        String path = created.headers().getFirst(HttpHeaders.LOCATION);
        assertThat(path).isEqualTo(CATEGORIES + "/" + created.text("$.id"));
        assertThat(created.headers().getETag()).isEqualTo("\"0\"");
        assertThat(created.text("$.name")).isEqualTo("Pets");
        assertThat(created.text("$.kind")).isEqualTo("expense");
        assertThat(created.text("$.color")).isEqualTo("#A1b2C3");
        assertThat(created.text("$.icon")).isEqualTo("paw-print");
        assertThat(created.number("$.sortOrder")).isEqualTo(8);

        Reply read = send(HttpMethod.GET, path, null, null).expect(200);
        assertThat(read.body()).isEqualTo(created.body());
        assertThat(read.headers().getETag()).isEqualTo("\"0\"");
    }

    @DisplayName("invalid categories are 400 and name the field")
    @ParameterizedTest(name = "{0} -> {1} {2}")
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '`',
            value = {
                "{'name':'Pets','color':'#112233','icon':'tag'}                              |kind     |required",
                "{'kind':'both','name':'Pets','color':'#112233','icon':'tag'}                |kind     |invalid",
                "{'kind':'expense','color':'#112233','icon':'tag'}                           |name     |required",
                "{'kind':'expense','name':null,'color':'#112233','icon':'tag'}               |name     |required",
                "{'kind':'expense','name':'','color':'#112233','icon':'tag'}                 |name     |invalid-size",
                "{'kind':'expense','name':' ','color':'#112233','icon':'tag'}                |name     |invalid-format",
                "{'kind':'expense','name':'Pets ','color':'#112233','icon':'tag'}            |name     |invalid-format",
                "{'kind':'expense','name':'P\\u0000s','color':'#112233','icon':'tag'}        |name     |invalid-format",
                "{'kind':'expense','name':'P\\ns','color':'#112233','icon':'tag'}            |name     |invalid-format",
                "{'kind':'expense','name':'Pets','color':'red','icon':'tag'}                 |color    |invalid-format",
                "{'kind':'expense','name':'Pets','color':'#112233','icon':'skull'}           |icon     |invalid",
                "{'kind':'expense','name':'Pets','color':'#112233','icon':'tag','id':'x'}    |id       |unknown-property",
                "{'kind':'expense','name':'Pets','color':'#112233','icon':'tag','userId':'x'}|userId   |unknown-property",
                "{'kind':'expense','name':'Pets','color':'#112233','icon':'tag','version':7} |version  |unknown-property",
                "{'kind':'expense','name':'Pets','color':'#112233','icon':'tag','sortOrder':0}|sortOrder|unknown-property",
                "{'kind':'expense','name':'Pets','color':'#112233','icon':'tag','createdAt':'x'}|createdAt|unknown-property",
            })
    void invalidCategory(String json, String field, String code) {
        Reply reply = send(HttpMethod.POST, CATEGORIES, null, json.replace('\'', '"'));

        assertFieldError(reply, field, code);
        assertThat(names()).hasSize(13);
    }

    @Test
    @DisplayName("a name has at most 50 characters")
    void nameLength() {
        create("x".repeat(50), "expense").expect(201);
        assertFieldError(create("y".repeat(51), "expense"), "name", "invalid-size");
    }

    @Test
    @DisplayName("names in any script and with markup are stored as they are")
    void unusualNames() {
        for (String name : List.of("Öl & Gas 🛢️", "食費", "<script>alert(1)</script>", "'; DROP TABLE x; --")) {
            Reply created = create(name, "expense").expect(201);
            assertThat(created.text("$.name")).isEqualTo(name);
        }
    }

    @Test
    @DisplayName("a name is unique per kind, ignoring case")
    void duplicateName() {
        create("fOOd", "expense").expectProblem(409, "category-name-taken");
        create("Food", "income").expect(201);
        create("Pets", "expense").expect(201);
        create("PETS", "expense").expectProblem(409, "category-name-taken");
    }

    @Test
    @DisplayName("another user's names don't matter")
    void namesPerUser() {
        create("Pets", "expense").expect(201);
        alice = sessions.signInNewUser();
        create("Pets", "expense").expect(201);
    }

    @Test
    @DisplayName("a deleted category frees its name, and can't come back while the name is taken")
    void deletedNameIsFree() {
        delete("Food").expect(204);
        String deleted = idOf("Food", true);
        String replacement = create("food", "expense").expect(201).text("$.id");

        restore(deleted).expectProblem(409, "category-name-taken");
        send(HttpMethod.PATCH, path(replacement), "\"0\"", "{\"name\":\"Groceries\"}")
                .expect(200);
        restore(deleted).expect(200);
    }

    @Test
    @DisplayName("of several simultaneous requests for the same name, one succeeds and the others get 409")
    void concurrentCreates() {
        assertThat(simultaneously(i -> create("Pets", "expense")))
                .containsExactlyInAnyOrder(201, 409, 409, 409, 409, 409);
    }

    @Test
    @DisplayName("200 categories are the limit, also for simultaneous requests and for restoring")
    void limit() {
        delete("Food").expect(204);
        users.as(
                alice.userId(),
                () -> jdbc.sql("""
                        INSERT INTO categories (id, user_id, name, kind, color, icon)
                        SELECT gen_random_uuid(), :user, 'Filler ' || n, 'income', '#112233', 'tag'
                        FROM generate_series(1, 187) n""").param("user", alice.userId()).update());

        assertThat(simultaneously(i -> create("Pets " + i, "expense")))
                .containsExactlyInAnyOrder(201, 422, 422, 422, 422, 422);
        create("Pets", "expense").expectProblem(422, "too-many-categories");
        restore(idOf("Food", true)).expectProblem(422, "too-many-categories");
    }

    @Test
    @DisplayName("a merge patch changes only what it contains")
    void patch() {
        String path = path(idOf("Food"));

        Reply renamed = send(HttpMethod.PATCH, path, "\"0\"", "{\"name\":\"Groceries\"}")
                .expect(200);
        assertThat(renamed.headers().getETag()).isEqualTo("\"1\"");
        assertThat(renamed.text("$.name")).isEqualTo("Groceries");
        assertThat(renamed.text("$.color")).isEqualTo("#ea580c");
        assertThat(renamed.text("$.icon")).isEqualTo("utensils");
        assertThat(renamed.number("$.sortOrder")).isEqualTo(1);

        Reply restyled = send(HttpMethod.PATCH, path, "\"1\"", "{\"color\":\"#000000\",\"icon\":\"coffee\"}")
                .expect(200);
        assertThat(restyled.text("$.name")).isEqualTo("Groceries");
        assertThat(restyled.text("$.color")).isEqualTo("#000000");
        assertThat(restyled.text("$.icon")).isEqualTo("coffee");
        assertThat(send(HttpMethod.GET, path, null, null).body()).isEqualTo(restyled.body());
    }

    @DisplayName("invalid patches are 400 and change nothing")
    @ParameterizedTest(name = "{0} -> {1} {2}")
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '`',
            value = {
                "{'name':null}               |name     |required",
                "{'name':' Pets'}            |name     |invalid-format",
                "{'color':'#12345'}          |color    |invalid-format",
                "{'icon':'skull'}            |icon     |invalid",
                "{'kind':'income'}           |kind     |unknown-property",
                "{'id':'x'}                  |id       |unknown-property",
                "{'userId':'x'}              |userId   |unknown-property",
                "{'version':9}               |version  |unknown-property",
                "{'createdAt':'2026-01-01'}  |createdAt|unknown-property",
                "{'deletedAt':'2026-01-01'}  |deletedAt|unknown-property",
            })
    void invalidPatch(String json, String field, String code) {
        String path = path(idOf("Food"));
        String before = send(HttpMethod.GET, path, null, null).body();

        assertFieldError(send(HttpMethod.PATCH, path, "\"0\"", json.replace('\'', '"')), field, code);

        assertThat(send(HttpMethod.GET, path, null, null).body()).isEqualTo(before);
    }

    @Test
    @DisplayName("renaming: another's name is 409, the own name in other letters is fine")
    void renameConflict() {
        String path = path(idOf("Food"));

        send(HttpMethod.PATCH, path, "\"0\"", "{\"name\":\"HOUSING\"}").expectProblem(409, "category-name-taken");
        send(HttpMethod.PATCH, path, "\"0\"", "{\"name\":\"FOOD\"}").expect(200);
    }

    @DisplayName("changing or deleting needs the current version")
    @ParameterizedTest
    @ValueSource(strings = {"PATCH", "DELETE"})
    void preconditions(String method) {
        HttpMethod verb = HttpMethod.valueOf(method);
        String path = path(idOf("Food"));
        String json = verb.equals(HttpMethod.PATCH) ? "{\"name\":\"Groceries\"}" : null;

        send(verb, path, null, json).expectProblem(428, "precondition-required");
        send(verb, path, "\"1\"", json).expectProblem(412, "precondition-failed");
        send(verb, path, "0", json).expectProblem(400, "validation-failed");
        assertThat(names()).contains("Food").hasSize(13);
    }

    @Test
    @DisplayName("of several simultaneous changes to the same version, one succeeds and the others get 412")
    void concurrentPatches() {
        String path = path(idOf("Food"));

        assertThat(simultaneously(i -> send(HttpMethod.PATCH, path, "\"0\"", "{\"name\":\"Food " + i + "\"}")))
                .containsExactlyInAnyOrder(200, 412, 412, 412, 412, 412);
    }

    @Test
    @DisplayName("a deleted category is gone, except from the list with deleted ones, until it is restored")
    void deleteAndRestore() {
        String id = idOf("Food");

        delete("Food").expect(204);

        assertThat(names()).doesNotContain("Food").hasSize(12);
        send(HttpMethod.GET, path(id), null, null).expectProblem(404, "not-found");
        send(HttpMethod.PATCH, path(id), "\"1\"", "{\"name\":\"X\"}").expectProblem(404, "not-found");
        send(HttpMethod.DELETE, path(id), "\"1\"", null).expectProblem(404, "not-found");
        Reply all = send(HttpMethod.GET, CATEGORIES + "?includeDeleted=true", null, null)
                .expect(200);
        assertThat(all.texts("$.items[?(@.deletedAt)].name")).containsExactly("Food");

        Reply restored = restore(id).expect(200);
        assertThat(restored.body()).doesNotContain("deletedAt");
        assertThat(restored.headers().getETag()).isEqualTo("\"2\"");
        assertThat(names()).startsWith("Housing", "Food", "Transport").hasSize(13);

        assertThat(restore(id).expect(200).headers().getETag())
                .as("restoring twice changes nothing")
                .isEqualTo("\"2\"");
    }

    @Test
    @DisplayName("a category with transactions can't be deleted until they are moved")
    void reassign() {
        String food = idOf("Food");
        String housing = idOf("Housing");
        addTransaction("Food", false);
        addTransaction("Food", false);
        addTransaction("Food", true);
        addTransaction("Transport", false);

        delete("Food").expectProblem(409, "category-in-use");
        Reply moved = reassign(food, housing).expect(200);

        assertThat(moved.number("$.movedTransactions")).isEqualTo(2);
        assertThat(transactions()).containsExactly("Housing 1", "Housing 1", "Housing 1", "Transport 0");
        delete("Food").expect(204);
    }

    @Test
    @DisplayName("deleted transactions don't keep a category in use")
    void deletedTransactionsDoNotCount() {
        addTransaction("Food", true);

        delete("Food").expect(204);
    }

    @Test
    @DisplayName("transactions can't move to another kind, the same category or an unknown one")
    void invalidReassignment() {
        String food = idOf("Food");
        addTransaction("Food", false);

        reassign(food, idOf("Salary")).expectProblem(422, "category-kind-mismatch");
        reassign(food, food).expectProblem(422, "same-category");
        reassign(food, UUID.randomUUID().toString()).expectProblem(404, "not-found");
        reassign(UUID.randomUUID().toString(), food).expectProblem(404, "not-found");
        assertFieldError(
                send(HttpMethod.POST, path(food) + "/reassign", null, "{\"targetId\":\"x\"}"),
                "targetId",
                "invalid-type");
        assertThat(transactions()).containsExactly("Food 0");
    }

    @Test
    @DisplayName("stores a new order for one kind; only moved categories get a new version")
    void reorder() {
        List<String> ids = idsOf("income");
        List<String> reordered = List.of(ids.get(0), ids.get(2), ids.get(1), ids.get(3), ids.get(4));

        order("income", reordered).expect(204);

        assertThat(names().subList(8, 13)).containsExactly("Salary", "Gifts", "Freelance", "Interest", "Other");
        assertThat(names()).startsWith("Housing", "Food");
        assertThat(send(HttpMethod.GET, path(ids.get(0)), null, null).headers().getETag())
                .isEqualTo("\"0\"");
        assertThat(send(HttpMethod.GET, path(ids.get(2)), null, null).headers().getETag())
                .isEqualTo("\"1\"");
    }

    @Test
    @DisplayName("an order must name every category of the kind exactly once")
    void invalidOrder() {
        List<String> ids = idsOf("income");
        String stranger = UUID.randomUUID().toString();

        order("income", ids.subList(0, 4)).expectProblem(422, "category-order-mismatch");
        order("income", with(ids, 4, ids.get(0))).expectProblem(422, "category-order-mismatch");
        order("income", with(ids, 4, stranger)).expectProblem(422, "category-order-mismatch");
        order("expense", ids).expectProblem(422, "category-order-mismatch");
        order("income", List.of()).expectProblem(422, "category-order-mismatch");
        delete("Salary").expect(204);
        order("income", ids).expectProblem(422, "category-order-mismatch");
    }

    @Test
    @DisplayName("an id that isn't a UUID is 400")
    void malformedId() {
        assertFieldError(send(HttpMethod.GET, path("1"), null, null), "categoryId", "invalid-type");
    }

    private Reply send(HttpMethod method, String path, String ifMatch, String json) {
        return alice.send(method, path, ifMatch, json);
    }

    private Reply create(String name, String kind) {
        return send(
                HttpMethod.POST,
                CATEGORIES,
                null,
                "{\"kind\":\"%s\",\"name\":\"%s\",\"color\":\"#A1b2C3\",\"icon\":\"paw-print\"}".formatted(kind, name));
    }

    private Reply delete(String name) {
        String path = path(idOf(name));
        String etag = send(HttpMethod.GET, path, null, null).headers().getETag();
        return send(HttpMethod.DELETE, path, etag, null);
    }

    private Reply restore(String id) {
        return send(HttpMethod.POST, path(id) + "/restore", null, null);
    }

    private Reply reassign(String id, String target) {
        return send(HttpMethod.POST, path(id) + "/reassign", null, "{\"targetId\":\"" + target + "\"}");
    }

    private Reply order(String kind, List<String> ids) {
        String list = ids.isEmpty() ? "" : "\"" + String.join("\",\"", ids) + "\"";
        return send(HttpMethod.PUT, CATEGORIES + "/order", null, "{\"kind\":\"" + kind + "\",\"ids\":[" + list + "]}");
    }

    private static List<String> with(List<String> ids, int position, String id) {
        List<String> changed = new java.util.ArrayList<>(ids);
        changed.set(position, id);
        return changed;
    }

    private static String path(String id) {
        return CATEGORIES + "/" + id;
    }

    private List<String> names() {
        return send(HttpMethod.GET, CATEGORIES, null, null).expect(200).texts("$.items[*].name");
    }

    private List<String> idsOf(String kind) {
        return send(HttpMethod.GET, CATEGORIES, null, null).texts("$.items[?(@.kind == '" + kind + "')].id");
    }

    private String idOf(String name) {
        return idOf(name, false);
    }

    private String idOf(String name, boolean deleted) {
        Reply list = send(HttpMethod.GET, CATEGORIES + "?includeDeleted=" + deleted, null, null);
        return list.texts("$.items[?(@.name == '" + name + "')].id").getFirst();
    }

    private static List<Integer> simultaneously(IntFunction<Reply> request) {
        List<CompletableFuture<Integer>> attempts = IntStream.range(0, 6)
                .mapToObj(i ->
                        CompletableFuture.supplyAsync(() -> request.apply(i).status()))
                .toList();
        return attempts.stream().map(CompletableFuture::join).toList();
    }

    private static void assertFieldError(Reply reply, String field, String code) {
        reply.expectProblem(400, "validation-failed");
        assertThat(reply.texts("$.errors[?(@.field == '" + field + "')].code"))
                .as(reply.body())
                .contains(code);
    }

    private void addTransaction(String category, boolean deleted) {
        users.as(
                alice.userId(),
                () -> jdbc.sql("""
                        INSERT INTO transactions
                            (id, user_id, kind, amount_minor, currency, category_id, date, deleted_at)
                        SELECT gen_random_uuid(), user_id, kind, 100, 'EUR', id, DATE '2026-01-31',
                            CASE WHEN :deleted THEN now() END
                        FROM categories WHERE name = :category""")
                        .param("deleted", deleted)
                        .param("category", category)
                        .update());
    }

    /** Category name and version of every transaction, deleted ones included. */
    private List<String> transactions() {
        return users.as(alice.userId(), () -> jdbc.sql("""
                        SELECT c.name || ' ' || t.version FROM transactions t
                        JOIN categories c ON c.id = t.category_id ORDER BY 1""").query(String.class).list());
    }
}
