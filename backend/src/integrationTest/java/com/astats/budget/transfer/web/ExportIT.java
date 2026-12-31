package com.astats.budget.transfer.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.astats.budget.ApiTest;
import com.astats.budget.TestSessions;
import com.astats.budget.TestSessions.Browser;
import com.astats.budget.TestSessions.Reply;
import com.astats.budget.TestUsers;
import java.util.Arrays;
import java.util.List;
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

/** {@code POST /exports/transactions.csv} over real HTTP. The format itself: TransactionCsvTest. */
@ApiTest
class ExportIT {

    private static final String EXPORT = "/api/v1/exports/transactions.csv";
    private static final String COLUMNS = "date,kind,amount,currency,category,note,id";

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
    @DisplayName("exports the user's transactions without the deleted ones, the newest first, and records it")
    void everything() {
        insert(alice, "Food", "EUR", "older", 1);
        insert(alice, "Salary", "JPY", "=1+1", 2);
        insert(alice, "Food", "EUR", "deleted", 3);
        users.as(
                alice.userId(),
                () -> jdbc.sql("UPDATE transactions SET deleted_at = now() WHERE note = 'deleted'")
                        .update());
        insert(sessions.signInNewUser(), "Food", "EUR", "of another user", 4);

        Reply reply = export("{}").expect(200);

        assertThat(lines(reply))
                .satisfiesExactly(
                        line -> assertThat(line).isEqualTo("\uFEFF" + COLUMNS),
                        line -> assertThat(line).startsWith("2026-01-02,income,100,JPY,Salary,'=1+1,"),
                        line -> assertThat(line).startsWith("2026-01-01,expense,1.00,EUR,Food,older,"));
        HttpHeaders headers = reply.headers();
        assertThat(headers.getFirst(HttpHeaders.CONTENT_TYPE)).isEqualToIgnoringCase("text/csv;charset=UTF-8");
        assertThat(headers.getFirst(HttpHeaders.CONTENT_DISPOSITION))
                .matches("attachment; filename=\"budget-transactions-\\d{4}-\\d{2}-\\d{2}\\.csv\"");
        assertThat(headers.getCacheControl()).contains("no-store");
        assertThat(headers.getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(exportsRecorded(headers.getFirst("X-Request-Id"))).isEqualTo(1);
    }

    @DisplayName("the filter works as in the list")
    @ParameterizedTest(name = "{0}")
    @ValueSource(
            strings = {
                "{}",
                "{\"kind\":\"income\"}",
                "{\"kind\":\"expense\",\"text\":\"NOTE 1\"}",
                "{\"dateFrom\":\"2026-01-05\",\"dateTo\":\"2026-01-09\"}",
                "{\"text\":\"100%\"}"
            })
    void filter(String filter) {
        insert(alice, "Food", "EUR", "note ", 1, 12);
        insert(alice, "Salary", "EUR", "note ", 1, 8);
        List<String> listed = alice.send(
                        HttpMethod.POST,
                        "/api/v1/transactions/search",
                        null,
                        "{\"size\":500,\"filter\":" + filter + "}")
                .expect(200)
                .texts("$.items[*].id");

        List<String> exported = lines(export(filter).expect(200)).stream()
                .skip(1)
                .map(line -> line.substring(line.lastIndexOf(',') + 1))
                .toList();

        assertThat(exported).isEqualTo(listed);
    }

    @DisplayName("an impossible filter is refused before the file begins, and not recorded as an export")
    @ParameterizedTest(name = "{0} -> {1} {2}")
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '`',
            value = {
                "{\"dateFrom\":\"2026-01-02\",\"dateTo\":\"2026-01-01\"} | 422 | date-range-reversed",
                "{\"dateFrom\":\"2016-01-01\",\"dateTo\":\"2026-01-01\"} | 422 | date-range-too-long",
                "{\"dateFrom\":\"0000-01-01\"}                         | 422 | date-out-of-range",
                "{\"userId\":\"x\"}                                    | 400 | validation-failed",
                "{\"sort\":\"date,desc\"}                              | 400 | validation-failed",
                "[]                                                    | 400 | malformed-json",
            })
    void refused(String filter, int status, String code) {
        Reply reply = export(filter);

        reply.expectProblem(status, code);
        assertThat(reply.headers().getFirst(HttpHeaders.CONTENT_DISPOSITION)).isNull();
        assertThat(exportsRecorded(reply.headers().getFirst("X-Request-Id"))).isZero();
    }

    /** The rows come in several batches. Something that ended the transaction in between would break the export. */
    @Test
    @DisplayName("exports more rows than are read at once")
    void manyRows() {
        insert(alice, "Food", "EUR", "note ", 1, 1_200);

        assertThat(lines(export("{}").expect(200))).hasSize(1 + 1_200).doesNotHaveDuplicates();
    }

    @DisplayName("if reading fails, the connection breaks: half a file must not look complete")
    @ParameterizedTest(name = "after {0} good rows")
    @ValueSource(ints = {0, 1_000})
    void failsHalfway(int goodRows) {
        // The newest come first, so this one comes last.
        insert(alice, "Food", "QQQ", "no such currency", 1);
        if (goodRows > 0) {
            insert(alice, "Food", "EUR", "x".repeat(400), 2, 1 + goodRows);
        }

        // Spring's client has the IOException in the message only.
        assertThatThrownBy(() -> export("{}")).hasMessageContaining("java.io.IOException: closed");
        assertThat(exportsRecorded()).isEqualTo(1);
        // The server is fine otherwise.
        assertThat(alice.send(HttpMethod.GET, "/api/v1/me", null, null).status())
                .isEqualTo(200);
    }

    private Reply export(String filter) {
        return alice.send(HttpMethod.POST, EXPORT, null, filter);
    }

    private static List<String> lines(Reply reply) {
        assertThat(reply.body()).endsWith("\r\n");
        return Arrays.asList(reply.body().split("\r\n"));
    }

    private int exportsRecorded() {
        return users.as(
                alice.userId(),
                () -> jdbc.sql("SELECT count(*) FROM audit_log WHERE event = 'DATA_EXPORTED' AND user_id = ?")
                        .param(alice.userId())
                        .query(Integer.class)
                        .single());
    }

    private int exportsRecorded(String requestId) {
        return users.as(
                alice.userId(),
                () -> jdbc.sql("SELECT count(*) FROM audit_log WHERE event = 'DATA_EXPORTED' AND request_id = ?")
                        .param(requestId)
                        .query(Integer.class)
                        .single());
    }

    private void insert(Browser user, String category, String currency, String note, int day) {
        insert(user, category, currency, note, day, day);
    }

    /** One transaction per day of 2026; the note ends with the day's number if there are several. */
    private void insert(Browser user, String category, String currency, String note, int first, int last) {
        users.as(
                user.userId(),
                () -> jdbc.sql("""
                        INSERT INTO transactions (id, user_id, kind, amount_minor, currency, category_id, date, note)
                        SELECT gen_random_uuid(), user_id, kind, 100, :currency, id, DATE '2025-12-31' + n,
                            :note || CASE WHEN :first < :last THEN n::text ELSE '' END
                        FROM categories, generate_series(:first, :last) n WHERE name = :category""")
                        .param("currency", currency)
                        .param("note", note)
                        .param("first", first)
                        .param("last", last)
                        .param("category", category)
                        .update());
    }
}
