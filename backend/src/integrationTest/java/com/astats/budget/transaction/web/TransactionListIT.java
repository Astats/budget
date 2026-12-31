package com.astats.budget.transaction.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.astats.budget.ApiTest;
import com.astats.budget.TestSessions;
import com.astats.budget.TestSessions.Browser;
import com.astats.budget.TestSessions.Reply;
import com.astats.budget.TestUsers;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.core.io.JsonStringEncoder;

/** {@code POST /transactions/search}, compared with filtering and sorting the same rows in Java. */
@ApiTest
class TransactionListIT {

    private static final String SEARCH = "/api/v1/transactions/search";
    private static final int ACTIVE = 60;

    private record Row(
            String id, String kind, long amount, String categoryId, String category, LocalDate date, String note) {}

    /** @param json a property of the filter */
    private record Condition(String json, Predicate<Row> matches) {}

    @Autowired
    TestSessions.Factory sessions;

    @Autowired
    TestUsers users;

    @Autowired
    JdbcClient jdbc;

    Browser alice;

    /** Alice's transactions that aren't deleted. */
    List<Row> rows;

    @BeforeEach
    void transactions() {
        alice = sessions.signInNewUser();
        Browser bob = sessions.signInNewUser();
        for (Browser user : List.of(alice, bob)) {
            // Few different values, so every sort has ties. "food" would sort after "Transport" by ASCII.
            // "Other" exists for both kinds. Every tenth one is deleted.
            users.as(user.userId(), () -> {
                jdbc.sql("UPDATE categories SET name = 'food' WHERE name = 'Food'")
                        .update();
                return jdbc.sql("""
                                INSERT INTO transactions
                                    (id, user_id, kind, amount_minor, currency, category_id, date, note, deleted_at)
                                SELECT gen_random_uuid(), user_id, kind, 1 + n % 7, 'EUR', id,
                                    DATE '2026-01-01' + n % 11, (ARRAY['Rent', 'the RENT', 'bread', ''])[1 + n % 4],
                                    CASE WHEN n > 12 THEN now() END
                                FROM categories, generate_series(1, 14) n
                                WHERE name IN ('food', 'Transport', 'Salary', 'Other')""").update();
            });
        }
        rows = users.as(alice.userId(), () -> jdbc.sql("""
                        SELECT t.id::text, t.kind, amount_minor AS amount, category_id::text, c.name AS category, date, note
                        FROM transactions t JOIN categories c ON c.id = category_id
                        WHERE t.deleted_at IS NULL""").query(Row.class).list());
        assertThat(rows).hasSize(ACTIVE);
    }

    @DisplayName("every combination of filters returns the right transactions in the right order")
    @ParameterizedTest(name = "{0}")
    @ValueSource(
            strings = {
                "date,desc",
                "date,asc",
                "amount,desc",
                "amount,asc",
                "category,desc",
                "category,asc",
                "kind,desc",
                "kind,asc"
            })
    void filtersAndSorts(String sort) {
        String food = categoryId("food", "expense");
        String salary = categoryId("Salary", "income");
        LocalDate from = LocalDate.of(2026, 1, 3);
        LocalDate to = LocalDate.of(2026, 1, 9);
        List<Condition> conditions = List.of(
                new Condition("\"kind\":\"expense\"", row -> row.kind().equals("expense")),
                new Condition(
                        "\"categoryIds\":[\"" + food + "\",\"" + salary + "\"]",
                        row -> row.categoryId().equals(food) || row.categoryId().equals(salary)),
                new Condition(
                        "\"dateFrom\":\"" + from + "\"", row -> !row.date().isBefore(from)),
                new Condition("\"dateTo\":\"" + to + "\"", row -> !row.date().isAfter(to)),
                new Condition(
                        "\"text\":\"rent\"",
                        row -> row.note().toLowerCase(Locale.ROOT).contains("rent")));

        for (int chosen = 0; chosen < 1 << conditions.size(); chosen++) {
            List<String> filter = new ArrayList<>();
            Predicate<Row> matches = row -> true;
            for (int i = 0; i < conditions.size(); i++) {
                if ((chosen & 1 << i) != 0) {
                    filter.add(conditions.get(i).json());
                    matches = matches.and(conditions.get(i).matches());
                }
            }
            String query = """
                    {"size":500,"sort":"%s","filter":{%s}}""".formatted(sort, String.join(",", filter));
            List<String> expected = rows.stream()
                    .filter(matches)
                    .sorted(order(sort))
                    .map(Row::id)
                    .toList();

            Reply reply = list(query).expect(200);

            assertThat(expected).as(query).isNotEmpty();
            assertThat(reply.texts("$.items[*].id")).as(query).isEqualTo(expected);
            assertThat(reply.number("$.totalItems")).as(query).isEqualTo(expected.size());
        }
    }

    @DisplayName("the pages together contain every transaction once, in order, despite equal sort values")
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"date,desc", "amount,asc", "category,desc", "kind,asc"})
    void pages(String sort) {
        List<String> ids = new ArrayList<>();
        for (int page = 0; page <= ACTIVE / 7; page++) {
            Reply reply = list("""
                    {"size":7,"page":%d,"sort":"%s"}""".formatted(page, sort)).expect(200);
            assertThat(reply.number("$.page")).isEqualTo(page);
            assertThat(reply.number("$.size")).isEqualTo(7);
            assertThat(reply.number("$.totalItems")).isEqualTo(ACTIVE);
            ids.addAll(reply.texts("$.items[*].id"));
        }

        assertThat(ids).isEqualTo(rows.stream().sorted(order(sort)).map(Row::id).toList());
    }

    @Test
    @DisplayName("by default: the newest 50, with every property")
    void defaults() {
        List<Row> expected = rows.stream().sorted(order("date,desc")).limit(50).toList();

        Reply reply = list("{}").expect(200);

        assertThat(reply.texts("$.items[*].id"))
                .isEqualTo(expected.stream().map(Row::id).toList());
        assertThat(reply.number("$.page")).isZero();
        assertThat(reply.number("$.size")).isEqualTo(50);
        Row first = expected.getFirst();
        assertThat(reply.text("$.items[0].kind")).isEqualTo(first.kind());
        assertThat(reply.number("$.items[0].amountMinor")).isEqualTo((int) first.amount());
        assertThat(reply.text("$.items[0].currency")).isEqualTo("EUR");
        assertThat(reply.text("$.items[0].categoryId")).isEqualTo(first.categoryId());
        assertThat(reply.text("$.items[0].date")).isEqualTo(first.date().toString());
        assertThat(reply.text("$.items[0].note")).isEqualTo(first.note());
    }

    @DisplayName("a page after the last one is empty and still has the total")
    @ParameterizedTest(name = "page {0} of size {1} has {2}")
    @CsvSource({"2,20,20", "3,20,0", "0,60,60", "1,60,0", "0,500,60", "59,1,1", "2147483647,500,0"})
    void pageEdges(int page, int size, int items) {
        Reply reply = list("""
                {"page":%d,"size":%d}""".formatted(page, size)).expect(200);

        assertThat(reply.texts("$.items[*].id")).hasSize(items);
        assertThat(reply.number("$.totalItems")).isEqualTo(ACTIVE);
    }

    @DisplayName("the search text is literal")
    @ParameterizedTest(name = "{0}")
    @ValueSource(
            strings = {
                "%' OR 1=1 --",
                "%",
                "_",
                "\\",
                "\\%",
                "%%",
                "a_b",
                "100%",
                "'",
                "''",
                "\"",
                "'; DROP TABLE transactions; --",
                ":userId",
                "?",
                "{text}",
                "a+b&c=d#e",
                "\uD83C\uDF55",
                "\u00C4RGER"
            })
    void literalText(String text) {
        insertNotes("before " + text + " after", "plain", "axb", "1000", "a b", "n");

        Reply reply = search(text).expect(200);

        assertThat(reply.texts("$.items[*].note")).containsExactly("before " + text + " after");
        assertThat(search(text.toLowerCase(Locale.ROOT)).expect(200).number("$.totalItems"))
                .isEqualTo(1);
        assertThat(list("{}").number("$.totalItems")).isEqualTo(ACTIVE + 6);
    }

    @Test
    @DisplayName("an empty search text matches everything")
    void emptyText() {
        assertThat(search("").expect(200).number("$.totalItems")).isEqualTo(ACTIVE);
    }

    @DisplayName("invalid values are 400 and name the property")
    @ParameterizedTest(name = "{0}: {1} -> {2} {3}")
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '\'',
            value = {
                "size              |0                              |size              |too-small",
                "size              |501                            |size              |too-large",
                "size              |\"ten\"                        |size              |invalid-type",
                "size              |null                           |size              |required",
                "page              |-1                             |page              |too-small",
                "page              |2147483648                     |page              |invalid-type",
                "sort              |\"note,asc\"                   |sort              |invalid",
                "sort              |\"DATE_ASC\"                   |sort              |invalid",
                "sort              |\"date,desc; SELECT 1\"        |sort              |invalid",
                "filter            |{\"kind\":\"both\"}            |filter.kind       |invalid",
                "filter            |{\"categoryIds\":[\"food\"]}   |filter.categoryIds[0]|invalid-type",
                "filter            |{\"dateFrom\":\"2026-02-30\"}  |filter.dateFrom   |invalid-type",
                "filter            |{\"dateTo\":\"31.01.2026\"}    |filter.dateTo     |invalid-type",
                "filter            |{\"userId\":\"x\"}             |filter.userId     |unknown-property",
            })
    void invalidValues(String name, String json, String field, String code) {
        list("{\"" + name + "\":" + json + "}").expectFieldError(field, code);
    }

    @Test
    @DisplayName("the search text and the number of categories are limited")
    void limits() {
        search("a\u0000b").expectFieldError("filter.text", "invalid-format");
        search("a".repeat(501)).expectFieldError("filter.text", "invalid-size");
        String category = "\"" + categoryId("food", "expense") + "\"";
        filter("\"categoryIds\":[" + String.join(",", Collections.nCopies(100, category)) + "]")
                .expect(200);
        filter("\"categoryIds\":[" + String.join(",", Collections.nCopies(101, category)) + "]")
                .expectFieldError("filter.categoryIds", "invalid-size");
    }

    @DisplayName("impossible date ranges are 422")
    @ParameterizedTest(name = "{0} to {1} -> {2}")
    @CsvSource({
        "2026-01-02, 2026-01-01, date-range-reversed",
        "2016-01-01, 2026-01-01, date-range-too-long",
        "0000-01-01, 2026-01-01, date-out-of-range",
        "0000-01-01, 0000-12-31, date-out-of-range"
    })
    void invalidRanges(String from, String to, String code) {
        range(from, to).expectProblem(422, code);
    }

    @Test
    @DisplayName("a range of one day and one of exactly ten years are fine")
    void validRanges() {
        long onDay = rows.stream()
                .filter(row -> row.date().equals(LocalDate.of(2026, 1, 5)))
                .count();

        assertThat(range("2026-01-05", "2026-01-05").expect(200).number("$.totalItems"))
                .isEqualTo((int) onDay);
        assertThat(range("2017-01-01", "2026-12-31").expect(200).number("$.totalItems"))
                .isEqualTo(ACTIVE);
    }

    @Test
    @DisplayName("SEC-W04: there is no way to search with a URL")
    void notInTheUrl() {
        Reply reply = alice.send(HttpMethod.GET, "/api/v1/transactions?q=rent", null, null);

        assertThat(reply.status()).isEqualTo(405);
    }

    private Reply list(String json) {
        return alice.send(HttpMethod.POST, SEARCH, null, json);
    }

    /** @param properties of the filter, as JSON */
    private Reply filter(String properties) {
        return list("{\"filter\":{" + properties + "}}");
    }

    private Reply range(String from, String to) {
        return filter("\"dateFrom\":\"" + from + "\",\"dateTo\":\"" + to + "\"");
    }

    private Reply search(String text) {
        return filter("\"text\":\"" + new String(JsonStringEncoder.getInstance().quoteAsCharArray(text)) + "\"");
    }

    private String categoryId(String name, String kind) {
        return rows.stream()
                .filter(row -> row.category().equals(name) && row.kind().equals(kind))
                .findFirst()
                .orElseThrow()
                .categoryId();
    }

    private void insertNotes(String... notes) {
        for (String note : notes) {
            users.as(alice.userId(), () -> jdbc.sql("""
                                    INSERT INTO transactions
                                        (id, user_id, kind, amount_minor, currency, category_id, date, note)
                                    SELECT gen_random_uuid(), user_id, kind, 1, 'EUR', id, DATE '2026-01-01', :note
                                    FROM categories WHERE name = 'food'""").param("note", note).update());
        }
    }

    private static Comparator<Row> order(String sort) {
        Comparator<Row> key = switch (sort.substring(0, sort.indexOf(','))) {
            case "date" -> Comparator.comparing(Row::date);
            case "amount" -> Comparator.comparingLong(Row::amount);
            case "category" ->
                Comparator.comparing((Row row) -> row.category().toLowerCase(Locale.ROOT))
                        .thenComparing(Row::kind);
            case "kind" -> Comparator.comparing(Row::kind);
            default -> throw new IllegalArgumentException(sort);
        };
        // As text, because Java compares the halves of a UUID as signed numbers and Postgres doesn't.
        Comparator<Row> ascending = key.thenComparing(Row::id);
        return sort.endsWith("desc") ? ascending.reversed() : ascending;
    }
}
