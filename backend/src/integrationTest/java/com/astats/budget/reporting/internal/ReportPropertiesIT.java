package com.astats.budget.reporting.internal;

import static org.assertj.core.api.Assertions.assertThat;

import com.astats.budget.ApiTest;
import com.astats.budget.TestClock;
import com.astats.budget.TestUsers;
import com.astats.budget.reporting.internal.ReportService.CategoryTotal;
import com.astats.budget.reporting.internal.ReportService.MonthlyTotal;
import com.astats.budget.reporting.internal.ReportService.PeriodTotals;
import com.astats.budget.shared.AmountMinor;
import com.astats.budget.shared.DateRange;
import com.astats.budget.shared.Kind;
import com.astats.budget.shared.MoneyTotal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Label;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.lifecycle.AfterProperty;
import net.jqwik.api.lifecycle.BeforeProperty;
import net.jqwik.time.api.Dates;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestContextManager;

/**
 * The reports of random ledgers, compared with adding up the same transactions in Java, for any current
 * date and any time zone of the database session.
 */
@ApiTest // for its clock
class ReportPropertiesIT {

    private static final LocalDate FIRST_DAY = LocalDate.of(2023, 1, 1);
    private static final LocalDate LAST_DAY = LocalDate.of(2026, 4, 30);

    /** The first half are income categories. */
    private static final int CATEGORIES = 4;

    record Entry(int category, long amount, String currency, LocalDate date, boolean deleted) {

        Kind kind() {
            return category < CATEGORIES / 2 ? Kind.INCOME : Kind.EXPENSE;
        }
    }

    @Autowired
    ReportService reports;

    @Autowired
    TestUsers users;

    @Autowired
    TestClock clock;

    @Autowired
    JdbcClient jdbc;

    UUID user;
    List<UUID> categories;

    /** jqwik has no Spring extension; this is what Spring's JUnit extension does. The context is shared. */
    @BeforeProperty
    void prepare() throws Exception {
        new TestContextManager(getClass()).prepareTestInstance(this);
        user = users.create();
        categories =
                IntStream.range(0, CATEGORIES).mapToObj(i -> UUID.randomUUID()).toList();
        users.as(user, () -> {
            for (int i = 0; i < CATEGORIES; i++) {
                jdbc.sql("""
                                INSERT INTO categories (id, user_id, name, kind, color, icon)
                                VALUES (?, ?, ?, ?, '#000000', 'tag')""")
                        .params(
                                categories.get(i),
                                user,
                                "Category " + i,
                                new Entry(i, 1, "EUR", FIRST_DAY, false).kind().apiValue())
                        .update();
            }
            return null;
        });
    }

    @AfterProperty
    void resetClock() {
        clock.reset();
    }

    @Property(tries = 200)
    @Label("every report equals the sums of a BigInteger model")
    void reportsEqualTheModel(
            @ForAll("ledgers") List<Entry> ledger,
            @ForAll("days") LocalDate oneDay,
            @ForAll("days") LocalDate otherDay,
            @ForAll("days") LocalDate today,
            @ForAll("times") LocalTime time,
            @ForAll("zones") String zone,
            @ForAll @IntRange(min = 1, max = 24) int months,
            @ForAll Kind kind,
            @ForAll("currencies") String currency) {
        DateRange period = oneDay.isBefore(otherDay) ? DateRange.of(oneDay, otherDay) : DateRange.of(otherDay, oneDay);
        clock.stopAt(today.atTime(time).toInstant(ZoneOffset.UTC));

        users.as(user, () -> {
            save(ledger);
            jdbc.sql("SELECT set_config('TimeZone', ?, true)")
                    .param(zone)
                    .query(String.class)
                    .single();

            assertThat(reports.totals(period)).isEqualTo(totals(ledger, period));
            assertThat(reports.byCategory(period, kind)).isEqualTo(byCategory(ledger, period, kind));
            assertThat(reports.monthly(months, currency))
                    .isEqualTo(monthly(ledger, YearMonth.from(today), months, currency));
            return null;
        });
    }

    @Example
    @Label("the last day of a year and the first of the next are in different months")
    void yearBoundary() {
        clock.stopAt(LocalDate.of(2026, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC));

        List<MonthlyTotal> monthly = users.as(user, () -> {
            save(List.of(
                    new Entry(0, 1, "EUR", LocalDate.of(2025, 11, 30), false),
                    new Entry(0, 20, "EUR", LocalDate.of(2025, 12, 1), false),
                    new Entry(2, 300, "EUR", LocalDate.of(2025, 12, 31), false),
                    new Entry(0, 4_000, "EUR", LocalDate.of(2026, 1, 1), false),
                    new Entry(2, 50_000, "EUR", LocalDate.of(2026, 1, 31), false),
                    new Entry(0, 600_000, "EUR", LocalDate.of(2026, 2, 1), false)));
            return reports.monthly(2, "EUR");
        });

        assertThat(monthly)
                .containsExactly(
                        new MonthlyTotal(YearMonth.of(2025, 12), money(20), money(300)),
                        new MonthlyTotal(YearMonth.of(2026, 1), money(4_000), money(50_000)));
    }

    @Provide
    Arbitrary<List<Entry>> ledgers() {
        return Combinators.combine(
                        Arbitraries.integers().between(0, CATEGORIES - 1),
                        Arbitraries.longs().between(AmountMinor.MIN, AmountMinor.MAX),
                        currencies(),
                        days(),
                        Arbitraries.of(false, false, false, true))
                .as(Entry::new)
                .list()
                .ofMaxSize(60);
    }

    @Provide
    Arbitrary<LocalDate> days() {
        return Dates.dates().between(FIRST_DAY, LAST_DAY);
    }

    @Provide
    Arbitrary<LocalTime> times() {
        return Arbitraries.of(LocalTime.MIN, LocalTime.NOON, LocalTime.of(23, 59, 59));
    }

    @Provide
    Arbitrary<String> zones() {
        return Arbitraries.of("UTC", "Europe/Berlin", "America/Los_Angeles", "Pacific/Kiritimati", "Etc/GMT+12");
    }

    @Provide
    Arbitrary<String> currencies() {
        return Arbitraries.of("EUR", "JPY", "KWD");
    }

    private void save(List<Entry> ledger) {
        jdbc.sql("DELETE FROM transactions").update(); // only this user's (row-level security)
        for (Entry entry : ledger) {
            jdbc.sql("""
                            INSERT INTO transactions
                                (id, user_id, kind, amount_minor, currency, category_id, date, deleted_at)
                            VALUES (gen_random_uuid(), ?, ?, ?, ?, ?, ?, CASE WHEN ? THEN now() END)""")
                    .params(
                            user,
                            entry.kind().apiValue(),
                            entry.amount(),
                            entry.currency(),
                            categories.get(entry.category()),
                            entry.date(),
                            entry.deleted())
                    .update();
        }
    }

    private static List<PeriodTotals> totals(List<Entry> ledger, DateRange period) {
        return Stream.of("EUR", "JPY", "KWD")
                .filter(currency -> ledger.stream().anyMatch(in(period).and(in(currency))))
                .map(currency -> new PeriodTotals(
                        currency,
                        sum(ledger, in(period).and(in(currency)).and(of(Kind.INCOME))),
                        sum(ledger, in(period).and(in(currency)).and(of(Kind.EXPENSE)))))
                .toList();
    }

    private List<CategoryTotal> byCategory(List<Entry> ledger, DateRange period, Kind kind) {
        List<CategoryTotal> expected = new ArrayList<>();
        for (int i = 0; i < CATEGORIES; i++) {
            int category = i;
            for (String currency : List.of("EUR", "JPY", "KWD")) {
                Predicate<Entry> matches =
                        in(period).and(in(currency)).and(of(kind)).and(entry -> entry.category() == category);
                if (ledger.stream().anyMatch(matches)) {
                    expected.add(new CategoryTotal(categories.get(i), currency, sum(ledger, matches)));
                }
            }
        }
        expected.sort(Comparator.comparing(CategoryTotal::currency)
                .thenComparing(total -> total.total().minor(), Comparator.reverseOrder())
                // As text, because Java compares the halves of a UUID as signed numbers and Postgres doesn't.
                .thenComparing(total -> total.categoryId().toString()));
        return expected;
    }

    private static List<MonthlyTotal> monthly(List<Entry> ledger, YearMonth current, int months, String currency) {
        List<MonthlyTotal> expected = new ArrayList<>();
        for (int ago = months - 1; ago >= 0; ago--) {
            YearMonth month = current.minusMonths(ago);
            Predicate<Entry> matches = active().and(in(currency))
                    .and(entry -> YearMonth.from(entry.date()).equals(month));
            expected.add(new MonthlyTotal(
                    month, sum(ledger, matches.and(of(Kind.INCOME))), sum(ledger, matches.and(of(Kind.EXPENSE)))));
        }
        return expected;
    }

    private static MoneyTotal sum(List<Entry> ledger, Predicate<Entry> matches) {
        return new MoneyTotal(ledger.stream()
                .filter(matches)
                .map(entry -> BigInteger.valueOf(entry.amount()))
                .reduce(BigInteger.ZERO, BigInteger::add));
    }

    private static Predicate<Entry> active() {
        return entry -> !entry.deleted();
    }

    private static Predicate<Entry> in(DateRange period) {
        return active().and(entry -> period.contains(entry.date()));
    }

    private static Predicate<Entry> in(String currency) {
        return entry -> entry.currency().equals(currency);
    }

    private static Predicate<Entry> of(Kind kind) {
        return entry -> entry.kind() == kind;
    }

    private static MoneyTotal money(long minor) {
        return new MoneyTotal(BigInteger.valueOf(minor));
    }
}
