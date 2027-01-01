package com.astats.budget.transfer.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.astats.budget.ApiTest;
import com.astats.budget.TestSessions;
import com.astats.budget.TestSessions.Browser;
import com.astats.budget.TestSessions.Reply;
import com.astats.budget.TestUsers;
import com.jayway.jsonpath.JsonPath;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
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

/** {@code GET /account/export} and {@code POST /account/restore} over real HTTP (BUILD_PLAN §4.5). */
@ApiTest
class BackupIT {

    private static final String EXPORT = "/api/v1/account/export";
    private static final String RESTORE = "/api/v1/account/restore?mode=";
    private static final int MB = 1024 * 1024;
    private static final String T1 = "2026-01-01T00:00:00Z";
    private static final String T2 = "2026-02-01T00:00:00Z";
    private static final String T3 = "2099-01-01T00:00:00Z";

    @Autowired
    TestSessions.Factory sessions;

    @Autowired
    TestUsers users;

    @Autowired
    JdbcClient jdbc;

    Browser alice;
    Browser bob;

    @BeforeEach
    void signIn() {
        alice = sessions.signInNewUser();
        bob = sessions.signInNewUser();
    }

    // --- export ----------------------------------------------------------------------------------

    @Test
    @DisplayName("exports settings, categories and transactions, also deleted ones, but only the user's own")
    void export() {
        add(alice, "Food", "lunch");
        add(alice, "Food", "deleted");
        execute(alice, "UPDATE transactions SET deleted_at = now() WHERE note = 'deleted'");
        execute(alice, "UPDATE categories SET deleted_at = now() WHERE name = 'Shopping'");
        add(bob, "Food", "of another user");

        Reply reply = export(alice);

        assertThat(reply.text("$.format")).isEqualTo("budget-cloud-export");
        assertThat(reply.number("$.version")).isEqualTo(1);
        assertThat(reply.text("$.settings.baseCurrency")).isEqualTo("EUR");
        assertThat(reply.texts("$.categories[*].name")).hasSize(13);
        assertThat(reply.texts("$.categories[?(@.deletedAt)].name")).containsExactly("Shopping");
        assertThat(reply.texts("$.transactions[*].note")).containsExactlyInAnyOrder("lunch", "deleted");
        assertThat(reply.texts("$.transactions[?(@.deletedAt)].note")).containsExactly("deleted");
        HttpHeaders headers = reply.headers();
        assertThat(headers.getFirst(HttpHeaders.CONTENT_TYPE)).isEqualTo("application/json");
        assertThat(headers.getFirst(HttpHeaders.CONTENT_DISPOSITION))
                .matches("attachment; filename=\"budget-account-\\d{4}-\\d{2}-\\d{2}\\.json\"");
        assertThat(headers.getCacheControl()).contains("no-store");
        assertThat(audited(alice, "DATA_EXPORTED")).isEqualTo(1);
    }

    // --- replace ---------------------------------------------------------------------------------

    @Test
    @DisplayName("replacing the data of another user gives identical data with new ids")
    void roundTrip() {
        restore(alice, "replace", golden()).expect(200);
        add(alice, "Food", "one more");
        add(bob, "Housing", "Bob's old data");
        String before = dataOf(alice);
        Reply file = export(alice);

        Reply result = restore(bob, "replace", file.body()).expect(200);

        Reply copy = export(bob);
        assertThat(active(copy, "categories")).containsExactlyInAnyOrderElementsOf(active(file, "categories"));
        assertThat(active(copy, "transactions")).containsExactlyInAnyOrderElementsOf(active(file, "transactions"));
        assertThat(all(copy, "categories")).containsAll(all(file, "categories"));
        assertThat(all(copy, "transactions")).containsAll(all(file, "transactions"));
        assertThat(JsonPath.<Object>read(copy.body(), "$.settings"))
                .isEqualTo(JsonPath.<Object>read(file.body(), "$.settings"));
        assertThat(copy.texts("$..id")).doesNotContainAnyElementsOf(file.texts("$..id"));
        // Three of the golden file, and the 13 that Alice had before.
        assertThat(counts(result)).containsExactly(16, 0, 4, 0);
        assertThat(dataOf(alice)).isEqualTo(before);
        assertThat(copy.texts("$.transactions[?(@.deletedAt)].note")).contains("Bob's old data");
        assertThat(audited(bob, "DATA_RESTORED")).isEqualTo(1);
    }

    @Test
    @DisplayName("the file of version 1 can still be restored")
    void goldenFile() {
        Reply result = restore(alice, "replace", golden()).expect(200);

        assertThat(counts(result)).containsExactly(3, 0, 3, 0);
        Reply copy = export(alice);
        Reply original = new Reply(200, new HttpHeaders(), golden());
        assertThat(all(copy, "categories")).containsAll(all(original, "categories"));
        assertThat(all(copy, "transactions")).containsExactlyInAnyOrderElementsOf(all(original, "transactions"));
        assertThat(copy.text("$.settings.locale")).isEqualTo("de-DE");
        assertThat(listed(alice)).containsExactlyInAnyOrder("=1+1; \"quoted\", <b>\n\tsecond line", "");
    }

    @Test
    @DisplayName("an empty file leaves nothing but the settings")
    void emptyFile() {
        add(alice, "Food", "lunch");

        assertThat(counts(restore(alice, "replace", file("", "")).expect(200))).containsExactly(0, 0, 0, 0);

        assertThat(activeNames(alice)).isEmpty();
        assertThat(listed(alice)).isEmpty();
    }

    // --- merge -----------------------------------------------------------------------------------

    @Test
    @DisplayName("of the same transaction or category the version with the newer updatedAt wins")
    void newerWins() {
        UUID food = categoryId(alice, "Food");
        UUID housing = categoryId(alice, "Housing");
        execute(alice, "UPDATE categories SET updated_at = '" + T2 + "'");
        UUID older = add(alice, "Food", "mine, newer");
        UUID newer = add(alice, "Food", "mine, older");
        UUID same = add(alice, "Food", "mine, same time");
        UUID gone = add(alice, "Food", "deleted in the file");
        UUID back = add(alice, "Food", "deleted here");
        execute(alice, "UPDATE transactions SET updated_at = '" + T2 + "'");
        execute(alice, "UPDATE transactions SET deleted_at = '" + T2 + "' WHERE note = 'deleted here'");
        String file = file(
                category(food, "expense", "Groceries", T3, null) + ","
                        + category(housing, "expense", "Old name", T1, null),
                String.join(
                        ",",
                        transaction(older, food, "file, older", T1, null),
                        transaction(newer, housing, "file, newer", T3, null),
                        transaction(same, food, "file, same time", T2, null),
                        transaction(gone, food, "deleted in the file", T3, T3),
                        transaction(back, food, "back again", T3, null),
                        transaction(UUID.randomUUID(), food, "only in the file", T1, null)));

        Reply result = restore(alice, "merge", file).expect(200);

        assertThat(counts(result)).containsExactly(0, 1, 1, 3);
        assertThat(listed(alice))
                .containsExactlyInAnyOrder(
                        "mine, newer", "file, newer", "mine, same time", "back again", "only in the file");
        assertThat(activeNames(alice)).contains("Groceries", "Housing").doesNotContain("Food", "Old name");
        assertThat(categoryId(alice, "Groceries")).isEqualTo(food);
        // The settings of the file are others.
        assertThat(export(alice).text("$.settings.locale")).isEqualTo("en");

        // Nothing is newer any more, and only the unknown id is added again.
        assertThat(counts(restore(alice, "merge", file).expect(200))).containsExactly(0, 0, 1, 0);
    }

    @Test
    @DisplayName("merging the own export changes nothing")
    void mergeOwnExport() {
        add(alice, "Food", "lunch");
        String before = dataOf(alice);

        Reply result = restore(alice, "merge", export(alice).body()).expect(200);

        assertThat(counts(result)).containsExactly(0, 0, 0, 0);
        assertThat(dataOf(alice)).isEqualTo(before);
    }

    @Test
    @DisplayName("a category of the file becomes the existing one with its name; others are added")
    void mergeByName() {
        UUID food = categoryId(alice, "Food");
        UUID foreignFood = UUID.randomUUID();
        UUID pets = UUID.randomUUID();
        UUID oldFood = UUID.randomUUID();

        Reply result = restore(
                        alice,
                        "merge",
                        file(
                                category(foreignFood, "expense", "FOOD", T3, null) + ","
                                        + category(pets, "expense", "Pets", T1, null) + ","
                                        + category(oldFood, "expense", "Food", T3, T3),
                                transaction(UUID.randomUUID(), foreignFood, "lunch", T1, null) + ","
                                        + transaction(UUID.randomUUID(), pets, "vet", T1, null)))
                .expect(200);

        assertThat(counts(result)).containsExactly(2, 0, 2, 0);
        assertThat(categoryId(alice, "Food")).isEqualTo(food);
        assertThat(categoryOf(alice, "lunch")).isEqualTo("Food");
        assertThat(categoryOf(alice, "vet")).isEqualTo("Pets");
    }

    @Test
    @DisplayName("a newer name that another category has isn't taken over, everything else is")
    void mergeNameTaken() {
        UUID food = categoryId(alice, "Food");

        Reply result = restore(alice, "merge", file(category(food, "expense", "housing", T3, null), ""))
                .expect(200);

        assertThat(counts(result)).containsExactly(0, 1, 0, 0);
        assertThat(categoryId(alice, "Food")).isEqualTo(food);
        assertThat(users.as(
                        alice.userId(),
                        () -> jdbc.sql("SELECT color FROM categories WHERE id = ?")
                                .param(food)
                                .query(String.class)
                                .single()))
                .isEqualTo("#112233");
    }

    /** The order in a file is the one of the user's list, so it says nothing about which change came first. */
    @DisplayName("names that move between categories don't depend on the order in the file")
    @ParameterizedTest(name = "reversed: {0}")
    @ValueSource(booleans = {false, true})
    void mergeMovedNames(boolean reversed) {
        UUID food = categoryId(alice, "Food");
        UUID housing = categoryId(alice, "Housing");
        UUID transport = categoryId(alice, "Transport");
        UUID health = categoryId(alice, "Health");
        add(alice, "Food", "own");
        UUID newFood = UUID.randomUUID();
        UUID newHealth = UUID.randomUUID();
        List<String> categories = List.of(
                category(newFood, "expense", "food", T1, null),
                category(food, "expense", "Housing", T3, null), // swapped with the next one
                category(housing, "expense", "Transport", T3, null),
                category(transport, "expense", "Trips", T3, null),
                category(newHealth, "expense", "Health", T1, null),
                category(health, "expense", "Health", T3, T3));

        Reply result = restore(
                        alice,
                        "merge",
                        file(
                                String.join(",", reversed ? categories.reversed() : categories),
                                transaction(UUID.randomUUID(), newFood, "lunch", T1, null)))
                .expect(200);

        assertThat(counts(result)).containsExactly(2, 4, 1, 0);
        assertThat(categoryId(alice, "Housing")).isEqualTo(food);
        assertThat(categoryId(alice, "Transport")).isEqualTo(housing);
        assertThat(categoryId(alice, "Trips")).isEqualTo(transport);
        assertThat(categoryId(alice, "Health")).isNotEqualTo(health);
        assertThat(categoryOf(alice, "own")).isEqualTo("Housing");
        assertThat(categoryOf(alice, "lunch")).isEqualTo("food");
    }

    @Test
    @DisplayName("two categories can swap their names")
    void mergeSwappedNames() {
        UUID food = categoryId(alice, "Food");
        UUID housing = categoryId(alice, "Housing");

        restore(
                        alice,
                        "merge",
                        file(
                                category(food, "expense", "Housing", T3, null) + ","
                                        + category(housing, "expense", "Food", T3, null),
                                ""))
                .expect(200);

        assertThat(categoryId(alice, "Housing")).isEqualTo(food);
        assertThat(categoryId(alice, "Food")).isEqualTo(housing);
    }

    /** "Health" is newer here and stays. So "Food" can't move there, and "Transport" can't become "Food". */
    @DisplayName("a name that isn't given up is missing for everyone who waits for it")
    @ParameterizedTest(name = "reversed: {0}")
    @ValueSource(booleans = {false, true})
    void mergeNamesNotGivenUp(boolean reversed) {
        UUID food = categoryId(alice, "Food");
        UUID transport = categoryId(alice, "Transport");
        List<String> categories = List.of(
                category(categoryId(alice, "Health"), "expense", "Sport", "2020-01-01T00:00:00Z", null),
                category(food, "expense", "Health", T3, null),
                category(transport, "expense", "Food", T3, null));

        restore(alice, "merge", file(String.join(",", reversed ? categories.reversed() : categories), ""))
                .expect(200);

        assertThat(categoryId(alice, "Food")).isEqualTo(food);
        assertThat(categoryId(alice, "Transport")).isEqualTo(transport);
        assertThat(activeNames(alice)).contains("Health").doesNotContain("Sport");
    }

    @Test
    @DisplayName("a deleted category that can't come back because of its name becomes the one with that name")
    void mergeDeletedNameTaken() {
        UUID food = categoryId(alice, "Food");
        UUID old = categoryId(alice, "Health");
        execute(alice, "UPDATE categories SET deleted_at = now(), updated_at = now() WHERE name = 'Health'");

        restore(
                        alice,
                        "merge",
                        file(
                                category(old, "expense", "FOOD", T3, null),
                                transaction(UUID.randomUUID(), old, "lunch", T1, null)))
                .expect(200);

        assertThat(categoryId(alice, "Food")).isEqualTo(food);
        assertThat(categoryOf(alice, "lunch")).isEqualTo("Food");
        assertThat(activeNames(alice)).doesNotContain("Health");
    }

    @Test
    @DisplayName("a category that active transactions use stays active")
    void mergeKeepsUsedCategories() {
        UUID food = categoryId(alice, "Food");
        UUID transport = categoryId(alice, "Transport");
        UUID health = categoryId(alice, "Health");
        add(alice, "Food", "here only");
        // Deleted here, and the file, which is older, still uses them. One has a successor of the same name.
        execute(
                alice,
                "UPDATE categories SET deleted_at = now(), updated_at = now() WHERE name IN ('Transport', 'Health')");
        alice.send(
                        HttpMethod.POST,
                        "/api/v1/categories",
                        null,
                        "{\"kind\":\"expense\",\"name\":\"HEALTH\",\"color\":\"#112233\",\"icon\":\"tag\"}")
                .expect(201);

        restore(
                        alice,
                        "merge",
                        file(
                                category(food, "expense", "Food", T3, T3) + ","
                                        + category(transport, "expense", "Transport", T1, null) + ","
                                        + category(health, "expense", "Health", T1, null),
                                transaction(UUID.randomUUID(), transport, "bus", T1, null) + ","
                                        + transaction(UUID.randomUUID(), health, "doctor", T1, null)))
                .expect(200);

        assertThat(activeNames(alice)).contains("Food", "Transport", "HEALTH").doesNotContain("Health");
        assertThat(categoryId(alice, "Food")).isEqualTo(food);
        assertThat(categoryOf(alice, "bus")).isEqualTo("Transport");
        assertThat(categoryOf(alice, "doctor")).isEqualTo("HEALTH");
    }

    @Test
    @DisplayName("merging more categories than a user can have is refused and changes nothing")
    void mergeTooManyCategories() {
        String file = file(
                IntStream.range(0, 190)
                        .mapToObj(i -> category(UUID.randomUUID(), "expense", "New " + i, T1, null))
                        .collect(Collectors.joining(",")),
                "");
        String before = dataOf(alice);

        restore(alice, "merge", file).expectProblem(422, "too-many-categories");

        assertThat(dataOf(alice)).isEqualTo(before);
        assertThat(counts(restore(alice, "replace", file).expect(200))).containsExactly(190, 0, 0, 0);
    }

    // --- other users -----------------------------------------------------------------------------

    @DisplayName("SEC-A01: a file with the ids of another user never touches that user's rows")
    @ParameterizedTest
    @ValueSource(strings = {"merge", "replace"})
    void idsOfAnotherUser(String mode) {
        UUID food = categoryId(alice, "Food");
        UUID lunch = add(alice, "Food", "lunch");
        String before = dataOf(alice);

        Reply result = restore(
                        bob,
                        mode,
                        file(
                                category(food, "expense", "Stolen", T3, null),
                                transaction(lunch, food, "stolen", T3, null)))
                .expect(200);

        assertThat(counts(result)).containsExactly(1, 0, 1, 0);
        assertThat(dataOf(alice)).isEqualTo(before);
        assertThat(listed(bob)).containsExactly("stolen");
        assertThat(export(bob).texts("$..id")).doesNotContain(food.toString(), lunch.toString());
    }

    // --- refused files ---------------------------------------------------------------------------

    @DisplayName("a file cut off anywhere is 400, and nothing is written")
    @ParameterizedTest(name = "after {0} % of it")
    @ValueSource(ints = {0, 1, 5, 20, 40, 60, 80, 95, 99})
    void truncated(int percent) {
        String golden = golden().strip();
        add(alice, "Food", "lunch");
        String before = dataOf(alice);

        for (String mode : List.of("replace", "merge")) {
            restore(alice, mode, golden.substring(0, golden.length() * percent / 100))
                    .expectProblem(400, "malformed-json");
        }

        assertThat(dataOf(alice)).isEqualTo(before);
        assertThat(audited(alice, "DATA_RESTORED")).isZero();
    }

    @DisplayName("files that aren't JSON, or not an object")
    @ParameterizedTest
    @ValueSource(strings = {"[]", "\"text\"", "null", "date,kind\n2026-01-01,expense", "{} {}", "{\"format\":"})
    void notAnExport(String body) {
        Reply reply = restore(alice, "replace", body);

        assertThat(reply.status()).as(reply.body()).isEqualTo(400);
    }

    @Test
    @DisplayName("something after the end of the file is refused too")
    void trailingContent() {
        restore(alice, "replace", golden() + "{}").expectProblem(400, "malformed-json");
    }

    @DisplayName("the first wrong value is named, and nothing is written")
    @ParameterizedTest(name = "{0} -> {1}: {2} {3}")
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '`',
            value = {
                "\"format\": \"budget-cloud-export\" | \"format\": \"other\"       | format                       | invalid",
                "\"format\": \"budget-cloud-export\" | \"format\": 1               | format                       | invalid",
                "\"format\": \"budget-cloud-export\",| ``                         | format                       | required",
                "\"version\": 1                     | \"version\": 0              | version                      | invalid",
                "\"version\": 1                     | \"version\": \"1\"          | version                      | invalid",
                "\"version\": 1                     | \"version\": 1, \"version\": 1 | version                   | invalid",
                "\"version\": 1                     | \"version\": 1, \"users\": [] | users                     | unknown-property",
                "2027-01-01T10:15:30.123456Z        | yesterday                   | exportedAt                   | invalid-type",
                "\"baseCurrency\": \"JPY\"          | \"baseCurrency\": \"XAU\"   | settings.baseCurrency        | invalid",
                "\"theme\": \"dark\"                | \"theme\": \"pink\"         | settings.theme               | invalid",
                "\"theme\": \"dark\"                | \"theme\": null             | settings.theme               | required",
                "\"locale\": \"de-DE\",            | ``                          | settings.locale              | required",
                "\"categories\": [                  | \"categories\": [ null,     | categories[0]                | required",
                "\"categories\": [                  | \"categories\": [ 5,        | categories[0]                | invalid-type",
                "\"name\": \"food\"                 | \"name\": \" food\"         | categories[2].name           | invalid",
                "\"icon\": \"tag\"                  | \"icon\": \"skull\"         | categories[2].icon           | invalid",
                "\"sortOrder\": 3                   | \"sortOrder\": 2147483647   | categories[1].sortOrder      | invalid",
                "\"sortOrder\": 3                   | \"userId\": \"x\"           | categories[1].userId         | unknown-property",
                "2026-02-03T04:05:06.789012Z        | 2026-02-03                  | categories[1].updatedAt      | invalid-type",
                "2026-02-03T04:05:06.789012Z        | -0001-02-03T04:05:06Z       | categories[1].updatedAt      | invalid",
                "\"amountMinor\": 1,                | \"amountMinor\": 0,         | transactions[2].amountMinor  | invalid",
                "\"amountMinor\": 1,                | \"amountMinor\": 1.5,       | transactions[2].amountMinor  | invalid-type",
                "\"amountMinor\": 1,                | \"amountMinor\": \"1\",     | transactions[2].amountMinor  | invalid-type",
                "\"amountMinor\": 1,                | ``                          | transactions[2].amountMinor  | required",
                "\"currency\": \"KWD\"              | \"currency\": \"KWX\"       | transactions[1].currency     | invalid",
                "\"note\": \"deleted\"              | \"note\": \"a\\u0000b\"     | transactions[2].note         | invalid",
                "9999-12-31                         | 2026-02-30                  | transactions[1].date         | invalid-type",
                "9999-12-31                         | +10000-01-01                | transactions[1].date         | invalid",
                "01980000-0000-7000-9000-000000000003 | 7                         | transactions[2].id           | invalid-type",
            })
    void wrongValue(String original, String replacement, String field, String code) {
        String golden = golden();
        assertThat(golden).contains(original.strip());
        String before = dataOf(alice);

        restore(alice, "replace", golden.replace(original.strip(), replacement)).expectFieldError(field, code);

        assertThat(dataOf(alice)).isEqualTo(before);
    }

    @DisplayName("parts that contradict each other are refused, and nothing is written")
    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(
            delimiter = '|',
            value = {
                // an unknown category
                "\"categoryId\": \"01980000-0000-7000-8000-000000000001\" | \"categoryId\": \"01980000-0000-7000-8000-00000000000f\"",
                // of the other kind
                "\"categoryId\": \"01980000-0000-7000-8000-000000000001\" | \"categoryId\": \"01980000-0000-7000-8000-000000000002\"",
                // deleted, but the transaction isn't
                "\"categoryId\": \"01980000-0000-7000-8000-000000000001\" | \"categoryId\": \"01980000-0000-7000-8000-000000000003\"",
                // ids that occur twice
                "01980000-0000-7000-8000-000000000003 | 01980000-0000-7000-8000-000000000001",
                "01980000-0000-7000-9000-000000000003 | 01980000-0000-7000-9000-000000000001",
            })
    void contradiction(String original, String replacement) {
        String golden = golden();
        assertThat(golden).contains(original);
        String before = dataOf(alice);

        for (String mode : List.of("replace", "merge")) {
            restore(alice, mode, golden.replace(original, replacement)).expectProblem(422, "export-inconsistent");
        }

        assertThat(dataOf(alice)).isEqualTo(before);
    }

    @DisplayName("two active categories with one name are a contradiction, also in other cases and letters")
    @ParameterizedTest
    @CsvSource({"Pets, Pets", "Pets, pETS", "Ārsts, āRSTS"})
    void sameNameTwice(String first, String second) {
        String file = file(
                category(UUID.randomUUID(), "expense", first, T1, null) + ","
                        + category(UUID.randomUUID(), "expense", second, T1, null),
                "");

        restore(alice, "replace", file).expectProblem(422, "export-inconsistent");
        restore(alice, "merge", file).expectProblem(422, "export-inconsistent");
    }

    @Test
    @DisplayName("a category with an own id but the other kind is a contradiction")
    void otherKind() {
        UUID food = categoryId(alice, "Food");

        restore(alice, "merge", file(category(food, "income", "Food", T3, null), ""))
                .expectProblem(422, "export-inconsistent");
    }

    @Test
    @DisplayName("a file of a newer version is refused as such, whatever is in it")
    void newerVersion() {
        restore(alice, "replace", "{\"format\":\"budget-cloud-export\",\"version\":2,\"accounts\":[{\"new\":true}]}")
                .expectProblem(422, "export-version-unsupported");
    }

    @Test
    @DisplayName("201 active categories, or 5,001 in all, are refused")
    void tooManyCategories() {
        restore(alice, "replace", file(categories(201, null), "")).expectProblem(422, "too-many-categories");
        restore(alice, "replace", file(categories(5_001, T1), "")).expectProblem(422, "export-too-large");
    }

    private static String categories(int count, String deletedAt) {
        return IntStream.range(0, count)
                .mapToObj(i -> category(UUID.randomUUID(), "expense", "Category " + i, T1, deletedAt))
                .collect(Collectors.joining(","));
    }

    // --- a broken export -------------------------------------------------------------------------

    @DisplayName("if reading fails, the connection breaks: half a file must not look complete")
    @ParameterizedTest(name = "{0} rows")
    @ValueSource(ints = {1, 2_000})
    void exportFailsHalfway(int rows) {
        users.as(alice.userId(), () -> jdbc.sql("""
                        INSERT INTO transactions (id, user_id, kind, amount_minor, currency, category_id, date, note)
                        SELECT gen_random_uuid(), user_id, kind, 100, CASE WHEN n = :rows THEN 'QQQ' ELSE 'EUR' END, id,
                            DATE '2026-01-31', repeat('x', 400)
                        FROM categories, generate_series(1, :rows) n WHERE name = 'Food'""").param("rows", rows).update());

        assertThatThrownBy(() -> export(alice)).hasMessageContaining("java.io.IOException: closed");
    }

    // --- the request -----------------------------------------------------------------------------

    @Test
    @DisplayName("SEC-A08: 20 MB are read, one byte more is 413, also without an announced length")
    void size() throws Exception {
        byte[] largest = (golden() + " ".repeat(20 * MB - golden().getBytes(StandardCharsets.UTF_8).length))
                .getBytes(StandardCharsets.UTF_8);
        assertThat(largest).hasSize(20 * MB);
        byte[] tooLarge = java.util.Arrays.copyOf(largest, 20 * MB + 1);
        tooLarge[20 * MB] = ' ';

        assertThat(post(HttpRequest.BodyPublishers.ofByteArray(largest)).statusCode())
                .isEqualTo(200);
        HttpResponse<String> announced = post(HttpRequest.BodyPublishers.ofByteArray(tooLarge));
        assertThat(announced.statusCode()).isEqualTo(413);
        assertThat(announced.body()).contains("payload-too-large");
        HttpResponse<String> chunked =
                post(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(tooLarge)));
        assertThat(chunked.statusCode()).isEqualTo(413);
        assertThat(chunked.body()).contains("payload-too-large");
    }

    @Test
    @DisplayName("the mode must be one of two, and the body JSON")
    void badRequests() {
        alice.send(HttpMethod.POST, "/api/v1/account/restore", null, golden()).expectFieldError("mode", "required");
        restore(alice, "append", golden()).expectFieldError("mode", "invalid-type");
        alice.upload(RESTORE + "merge", "v1.json", golden().getBytes(StandardCharsets.UTF_8))
                .expectProblem(415, "unsupported-media-type");
    }

    // --- helpers ---------------------------------------------------------------------------------

    private static String golden() {
        try {
            return Files.readString(Path.of("..", "test-data", "export", "v1.json"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String file(String categories, String transactions) {
        return """
                {"format":"budget-cloud-export","version":1,"exportedAt":"2026-12-31T00:00:00Z",
                 "settings":{"baseCurrency":"USD","locale":"lv","theme":"dark"},
                 "categories":[%s],"transactions":[%s]}""".formatted(categories, transactions);
    }

    private static String category(UUID id, String kind, String name, String updatedAt, String deletedAt) {
        return """
                {"id":"%s","kind":"%s","name":"%s","color":"#112233","icon":"tag","sortOrder":9,
                 "createdAt":"2026-01-01T00:00:00Z","updatedAt":"%s"%s}""".formatted(id, kind, name, updatedAt, deleted(deletedAt));
    }

    private static String transaction(UUID id, UUID category, String note, String updatedAt, String deletedAt) {
        return """
                {"id":"%s","kind":"expense","amountMinor":100,"currency":"EUR","categoryId":"%s","date":"2026-01-31",
                 "note":"%s","createdAt":"2026-01-01T00:00:00Z","updatedAt":"%s"%s}""".formatted(id, category, note, updatedAt, deleted(deletedAt));
    }

    private static String deleted(String at) {
        return at == null ? "" : ",\"deletedAt\":\"" + at + "\"";
    }

    private Reply export(Browser user) {
        return user.send(HttpMethod.GET, EXPORT, null, null).expect(200);
    }

    private Reply restore(Browser user, String mode, String file) {
        return user.send(HttpMethod.POST, RESTORE + mode, null, file);
    }

    private HttpResponse<String> post(HttpRequest.BodyPublisher body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + alice.port() + RESTORE + "replace"))
                .header("Content-Type", "application/json")
                .header(
                        "Cookie",
                        TestSessions.SESSION_COOKIE + "=" + alice.cookie() + "; XSRF-TOKEN=" + TestSessions.CSRF_TOKEN)
                .header("X-XSRF-TOKEN", TestSessions.CSRF_TOKEN)
                .POST(body)
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    private static List<Integer> counts(Reply result) {
        return List.of(
                result.number("$.addedCategories"),
                result.number("$.updatedCategories"),
                result.number("$.addedTransactions"),
                result.number("$.updatedTransactions"));
    }

    /** The entries with names instead of ids, which differ between accounts. */
    private static List<Map<String, Object>> all(Reply export, String list) {
        Map<Object, Object> names = new HashMap<>();
        for (Map<String, Object> category : JsonPath.<List<Map<String, Object>>>read(export.body(), "$.categories")) {
            names.put(category.get("id"), category.get("kind") + "/" + category.get("name"));
        }
        return JsonPath.<List<Map<String, Object>>>read(export.body(), "$." + list).stream()
                .map(entry -> {
                    Map<String, Object> values = new HashMap<>(entry);
                    values.remove("id");
                    values.computeIfPresent("categoryId", (key, id) -> names.get(id));
                    values.computeIfPresent("amountMinor", (key, amount) -> ((Number) amount).longValue());
                    return values;
                })
                .toList();
    }

    private static List<Map<String, Object>> active(Reply export, String list) {
        return all(export, list).stream()
                .filter(entry -> !entry.containsKey("deletedAt"))
                .toList();
    }

    private UUID add(Browser user, String category, String note) {
        UUID id = UUID.randomUUID();
        users.as(user.userId(), () -> jdbc.sql("""
                        INSERT INTO transactions (id, user_id, kind, amount_minor, currency, category_id, date, note)
                        SELECT ?, user_id, kind, 100, 'EUR', id, DATE '2026-01-31', ? FROM categories
                        WHERE name = ? AND deleted_at IS NULL""").params(id, note, category).update());
        return id;
    }

    private void execute(Browser user, String sql) {
        users.as(user.userId(), () -> jdbc.sql(sql).update());
    }

    private UUID categoryId(Browser user, String name) {
        return users.as(
                user.userId(),
                () -> jdbc.sql("SELECT id FROM categories WHERE name = ? AND deleted_at IS NULL")
                        .param(name)
                        .query(UUID.class)
                        .single());
    }

    private String categoryOf(Browser user, String note) {
        return users.as(
                user.userId(),
                () -> jdbc.sql("""
                        SELECT c.name FROM transactions t JOIN categories c ON c.id = t.category_id
                        WHERE t.note = ? AND c.deleted_at IS NULL""").param(note).query(String.class).single());
    }

    private List<String> activeNames(Browser user) {
        return user.send(HttpMethod.GET, "/api/v1/categories", null, null).texts("$.items[*].name");
    }

    private List<String> listed(Browser user) {
        return user.send(HttpMethod.POST, "/api/v1/transactions/search", null, "{}")
                .expect(200)
                .texts("$.items[*].note");
    }

    private int audited(Browser user, String event) {
        return users.as(
                user.userId(),
                () -> jdbc.sql("SELECT count(*) FROM audit_log WHERE event = ? AND user_id = ?")
                        .params(event, user.userId())
                        .query(Integer.class)
                        .single());
    }

    private String dataOf(Browser user) {
        return users.as(user.userId(), () -> jdbc.sql("""
                        SELECT (SELECT string_agg(c::text, ';' ORDER BY id) FROM categories c)
                            || coalesce((SELECT string_agg(t::text, ';' ORDER BY id) FROM transactions t), '')
                            || (SELECT s::text FROM user_settings s)""").query(String.class).single());
    }
}
