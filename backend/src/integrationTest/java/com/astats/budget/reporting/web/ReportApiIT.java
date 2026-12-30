package com.astats.budget.reporting.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.astats.budget.ApiTest;
import com.astats.budget.TestClock;
import com.astats.budget.TestSessions;
import com.astats.budget.TestSessions.Browser;
import com.astats.budget.TestSessions.Reply;
import com.astats.budget.TestUsers;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The reports over HTTP. {@code ReportPropertiesIT} checks the sums themselves. */
@ApiTest
class ReportApiIT {

    private static final String REPORTS = "/api/v1/reports/";
    private static final String JANUARY = "dateFrom=2026-01-01&dateTo=2026-01-31";
    private static final LocalDate IN_JANUARY = LocalDate.of(2026, 1, 15);

    @Autowired
    TestSessions.Factory sessions;

    @Autowired
    TestUsers users;

    @Autowired
    TestClock clock;

    @Autowired
    JdbcClient jdbc;

    Browser alice;
    Browser bob;

    @BeforeEach
    void twoUsers() {
        alice = sessions.signInNewUser();
        bob = sessions.signInNewUser();
    }

    @AfterEach
    void resetClock() {
        clock.reset();
    }

    @Test
    @DisplayName("totals: income, expense and balance of each currency, only of the user's own active transactions")
    void totals() {
        add(alice, "Salary", 300_000, "EUR", LocalDate.of(2026, 1, 1));
        add(alice, "Food", 1_250, "EUR", LocalDate.of(2026, 1, 31));
        add(alice, "Food", 700, "JPY", IN_JANUARY);
        add(alice, "Food", 5, "EUR", LocalDate.of(2025, 12, 31));
        add(alice, "Food", 5, "EUR", LocalDate.of(2026, 2, 1));
        add(bob, "Food", 9, "EUR", IN_JANUARY);
        add(alice, "Housing", 11, "USD", IN_JANUARY);
        users.as(
                alice.userId(),
                () -> jdbc.sql("UPDATE transactions SET deleted_at = now() WHERE currency = 'USD'")
                        .update());

        Reply reply = get("totals?" + JANUARY).expect(200);

        assertThat(reply.texts("$.items[*].currency")).containsExactly("EUR", "JPY");
        assertThat(reply.texts("$.items[*].income")).containsExactly("300000", "0");
        assertThat(reply.texts("$.items[*].expense")).containsExactly("1250", "700");
        assertThat(reply.texts("$.items[*].balance")).containsExactly("298750", "-700");
    }

    @Test
    @DisplayName("by-category: one kind, by currency and then the largest first")
    void byCategory() {
        add(alice, "Food", 100, "EUR", IN_JANUARY);
        add(alice, "Food", 150, "EUR", IN_JANUARY);
        add(alice, "Housing", 900, "EUR", IN_JANUARY);
        add(alice, "Food", 5_000, "USD", IN_JANUARY);
        add(alice, "Salary", 7_000, "EUR", IN_JANUARY);
        add(bob, "Food", 9, "EUR", IN_JANUARY);

        Reply expenses = get("by-category?kind=expense&" + JANUARY).expect(200);
        Reply income = get("by-category?kind=income&" + JANUARY).expect(200);

        assertThat(expenses.texts("$.items[*].categoryId"))
                .containsExactly(categoryId("Housing"), categoryId("Food"), categoryId("Food"));
        assertThat(expenses.texts("$.items[*].currency")).containsExactly("EUR", "EUR", "USD");
        assertThat(expenses.texts("$.items[*].total")).containsExactly("900", "250", "5000");
        assertThat(income.texts("$.items[*].categoryId")).containsExactly(categoryId("Salary"));
        assertThat(income.texts("$.items[*].total")).containsExactly("7000");
    }

    @Test
    @DisplayName("monthly: 12 months up to the current one by default, with zeros for those without transactions")
    void monthly() {
        clock.stop();
        YearMonth current = YearMonth.now(clock);
        add(alice, "Food", 1_250, "EUR", current.atDay(1));
        add(alice, "Salary", 300_000, "EUR", current.minusMonths(11).atEndOfMonth());
        add(alice, "Salary", 1, "EUR", current.minusMonths(12).atEndOfMonth());
        add(alice, "Food", 2, "USD", current.atDay(1));
        add(bob, "Food", 9, "EUR", current.atDay(1));

        Reply reply = get("monthly?currency=EUR").expect(200);

        assertThat(reply.texts("$.items[*].month"))
                .isEqualTo(IntStream.rangeClosed(-11, 0)
                        .mapToObj(i -> current.plusMonths(i).toString())
                        .toList());
        List<String> income = reply.texts("$.items[*].income");
        List<String> expense = reply.texts("$.items[*].expense");
        assertThat(income.getFirst()).isEqualTo("300000");
        assertThat(income.subList(1, 12)).containsOnly("0");
        assertThat(expense.subList(0, 11)).containsOnly("0");
        assertThat(expense.getLast()).isEqualTo("1250");
        assertThat(get("monthly?currency=EUR&months=24").expect(200).texts("$.items[*].month"))
                .hasSize(24);
    }

    @Test
    @DisplayName("without transactions there are no totals")
    void nothing() {
        assertThat(get("totals?" + JANUARY).expect(200).body()).isEqualTo("{\"items\":[]}");
        assertThat(get("by-category?kind=income&" + JANUARY).expect(200).body()).isEqualTo("{\"items\":[]}");
    }

    @Test
    @DisplayName("a sum beyond 2^53 is exact")
    void largeSums() {
        add(alice, "Food", 1, "EUR", IN_JANUARY);
        users.as(alice.userId(), () -> jdbc.sql("""
                        INSERT INTO transactions (id, user_id, kind, amount_minor, currency, category_id, date)
                        SELECT gen_random_uuid(), user_id, kind, 10000000000000, currency, category_id, date
                        FROM transactions, generate_series(1, 1000)""").update());

        assertThat(get("totals?" + JANUARY).expect(200).text("$.items[0].balance"))
                .isEqualTo("-10000000000000001");
    }

    @DisplayName("missing and invalid parameters are 400 and name the parameter")
    @ParameterizedTest(name = "{0}: {1} -> {2}")
    @CsvSource({
        "totals?dateTo=2026-01-31, dateFrom, required",
        "totals?dateFrom=2026-01-01, dateTo, required",
        "totals?dateFrom=2026-02-30&dateTo=2026-03-01, dateFrom, invalid-type",
        "by-category?dateFrom=2026-01-01&dateTo=2026-01-31, kind, required",
        "by-category?dateFrom=2026-01-01&dateTo=2026-01-31&kind=both, kind, invalid-type",
        "by-category?kind=income&dateTo=2026-01-31, dateFrom, required",
        "monthly?months=12, currency, required",
        "monthly?currency=eur, currency, invalid-format",
        "monthly?currency=EUR&months=0, months, too-small",
        "monthly?currency=EUR&months=25, months, too-large",
        "monthly?currency=EUR&months=all, months, invalid-type"
    })
    void invalidParameters(String request, String field, String code) {
        get(request).expectFieldError(field, code);
    }

    @DisplayName("impossible date ranges and currencies are 422")
    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
        "totals?dateFrom=2026-01-02&dateTo=2026-01-01, date-range-reversed",
        "totals?dateFrom=2016-01-01&dateTo=2026-01-01, date-range-too-long",
        "totals?dateFrom=0000-12-31&dateTo=0001-01-01, date-out-of-range",
        "by-category?kind=income&dateFrom=2026-01-02&dateTo=2026-01-01, date-range-reversed",
        "monthly?currency=ABC, unknown-currency",
        "monthly?currency=XAU, unknown-currency"
    })
    void impossibleParameters(String request, String code) {
        get(request).expectProblem(422, code);
    }

    private Reply get(String report) {
        return alice.send(HttpMethod.GET, REPORTS + report, null, null);
    }

    private void add(Browser user, String category, long amount, String currency, LocalDate date) {
        users.as(
                user.userId(),
                () -> jdbc.sql("""
                        INSERT INTO transactions (id, user_id, kind, amount_minor, currency, category_id, date)
                        SELECT gen_random_uuid(), user_id, kind, ?, ?, id, ? FROM categories WHERE name = ?""").params(amount, currency, date, category).update());
    }

    private String categoryId(String name) {
        return users.as(
                alice.userId(),
                () -> jdbc.sql("SELECT id::text FROM categories WHERE name = ?")
                        .param(name)
                        .query(String.class)
                        .single());
    }
}
