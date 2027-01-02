package com.astats.budget.reporting.internal;

import com.astats.budget.shared.CurrencyCode;
import com.astats.budget.shared.CurrentUser;
import com.astats.budget.shared.DateRange;
import com.astats.budget.shared.Kind;
import com.astats.budget.shared.MoneyTotal;
import com.astats.budget.shared.UnprocessableEntityException;
import io.micrometer.observation.annotation.Observed;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sums of the signed-in user's transactions, computed by the database for each currency on its own
 * (ADR 0013). Reads the {@code transactions} table directly rather than through that module, which would
 * have to load every row.
 */
@Service
@Observed
@Transactional(readOnly = true)
public class ReportService {

    public record PeriodTotals(String currency, MoneyTotal income, MoneyTotal expense) {

        public MoneyTotal balance() {
            return income.minus(expense);
        }
    }

    public record CategoryTotal(UUID categoryId, String currency, MoneyTotal total) {}

    public record MonthlyTotal(YearMonth month, MoneyTotal income, MoneyTotal expense) {}

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final Clock clock;

    ReportService(JdbcClient jdbc, CurrentUser currentUser, Clock clock) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.clock = clock;
    }

    /** One item for each currency used in the period, by currency. */
    public List<PeriodTotals> totals(DateRange period) {
        return jdbc.sql("""
                        SELECT currency,
                            coalesce(sum(amount_minor) FILTER (WHERE kind = 'income'), 0) AS income,
                            coalesce(sum(amount_minor) FILTER (WHERE kind = 'expense'), 0) AS expense
                        FROM transactions
                        WHERE user_id = :userId AND deleted_at IS NULL AND date BETWEEN :from AND :to
                        GROUP BY currency
                        ORDER BY currency""")
                .param("userId", currentUser.requireId())
                .param("from", period.from())
                .param("to", period.to())
                .query((row, number) ->
                        new PeriodTotals(row.getString("currency"), total(row, "income"), total(row, "expense")))
                .list();
    }

    /** By currency, then the largest total first. A category with transactions can't be a deleted one. */
    public List<CategoryTotal> byCategory(DateRange period, Kind kind) {
        return jdbc.sql("""
                        SELECT category_id, currency, sum(amount_minor) AS total
                        FROM transactions
                        WHERE user_id = :userId AND deleted_at IS NULL AND kind = :kind
                            AND date BETWEEN :from AND :to
                        GROUP BY category_id, currency
                        ORDER BY currency, total DESC, category_id""")
                .param("userId", currentUser.requireId())
                .param("kind", kind.apiValue())
                .param("from", period.from())
                .param("to", period.to())
                .query((row, number) -> new CategoryTotal(
                        row.getObject("category_id", UUID.class), row.getString("currency"), total(row, "total")))
                .list();
    }

    /** The last {@code months} months, oldest first, up to the current one in UTC. */
    public List<MonthlyTotal> monthly(int months, String currency) {
        if (!CurrencyCode.isValid(currency)) {
            throw new UnprocessableEntityException("unknown-currency");
        }
        YearMonth last = YearMonth.now(clock);
        YearMonth first = last.minusMonths(months - 1L);
        Map<YearMonth, MonthlyTotal> found = monthsWithTransactions(first, last, currency).stream()
                .collect(Collectors.toMap(MonthlyTotal::month, Function.identity()));
        return Stream.iterate(first, month -> month.plusMonths(1))
                .limit(months)
                .map(month -> found.getOrDefault(month, new MonthlyTotal(month, MoneyTotal.ZERO, MoneyTotal.ZERO)))
                .toList();
    }

    private List<MonthlyTotal> monthsWithTransactions(YearMonth first, YearMonth last, String currency) {
        // date_trunc takes no date. As a timestamp it stays free of time zones; by default it would become
        // a timestamptz in the session's zone, and only the cast back would undo that.
        return jdbc.sql("""
                        SELECT date_trunc('month', date::timestamp)::date AS month,
                            coalesce(sum(amount_minor) FILTER (WHERE kind = 'income'), 0) AS income,
                            coalesce(sum(amount_minor) FILTER (WHERE kind = 'expense'), 0) AS expense
                        FROM transactions
                        WHERE user_id = :userId AND deleted_at IS NULL AND currency = :currency
                            AND date BETWEEN :from AND :to
                        GROUP BY month""")
                .param("userId", currentUser.requireId())
                .param("currency", currency)
                .param("from", first.atDay(1))
                .param("to", last.atEndOfMonth())
                .query((row, number) -> new MonthlyTotal(
                        YearMonth.from(row.getObject("month", LocalDate.class)),
                        total(row, "income"),
                        total(row, "expense")))
                .list();
    }

    /** Postgres sums bigint as numeric, so a sum can't overflow. */
    private static MoneyTotal total(ResultSet row, String column) throws SQLException {
        return new MoneyTotal(row.getBigDecimal(column).toBigIntegerExact());
    }
}
