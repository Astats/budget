package com.astats.budget.transaction.internal;

import com.astats.budget.shared.AmountMinor;
import com.astats.budget.shared.CurrencyCode;
import com.astats.budget.shared.Kind;
import com.astats.budget.transaction.TransactionReader.Row;
import com.astats.budget.transaction.TransactionSelection;
import com.astats.budget.transaction.internal.TransactionService.Sort;
import com.astats.budget.transaction.internal.TransactionService.Transaction;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The transaction list (ADR 0012) and everything at once for an export (ADR 0020). The SQL is put together from constants in this class only; every value
 * from the request is a bind parameter.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class TransactionSearch {

    /** A statement and the values of its named parameters. */
    record Statement(String sql, Map<String, Object> parameters) {}

    private static final String JOIN_CATEGORIES =
            " JOIN categories c ON c.user_id = t.user_id AND c.id = t.category_id";

    /** Rows fetched at a time. Within a transaction, the driver then reads with a cursor instead of all at once. */
    private static final int FETCH_SIZE = 500;

    private final JdbcClient jdbc;

    TransactionSearch(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    long count(UUID userId, TransactionSelection filter) {
        Statement where = where(userId, filter);
        return jdbc.sql("SELECT count(*) FROM transactions t" + where.sql())
                .params(where.parameters())
                .query(Long.class)
                .single();
    }

    List<Transaction> find(UUID userId, TransactionSelection filter, Sort sort, int limit, long offset) {
        Statement select = select(userId, filter, sort, limit, offset);
        return jdbc.sql(select.sql())
                .params(select.parameters())
                .query(TransactionSearch::toTransaction)
                .list();
    }

    /** All of them, the newest first. Only a few are in memory at any time. */
    void forEach(UUID userId, TransactionSelection filter, Consumer<Row> action) {
        Statement where = where(userId, filter);
        String sql = """
                SELECT t.id, t.kind, t.amount_minor, t.currency, c.name AS category, t.date, t.note
                FROM transactions t""" + JOIN_CATEGORIES + where.sql() + " ORDER BY " + orderBy(Sort.DATE_DESC);
        jdbc.sql(sql)
                .withFetchSize(FETCH_SIZE)
                .params(where.parameters())
                .query((ResultSet row) -> action.accept(toRow(row)));
    }

    static Statement select(UUID userId, TransactionSelection filter, Sort sort, int limit, long offset) {
        Statement where = where(userId, filter);
        Map<String, Object> parameters = new HashMap<>(where.parameters());
        parameters.put("limit", limit);
        parameters.put("offset", offset);
        String sql = """
                SELECT t.id, t.kind, t.amount_minor, t.currency, t.category_id, t.date, t.note, t.version
                FROM transactions t""" + join(sort) + where.sql() + " ORDER BY " + orderBy(sort) + " LIMIT :limit OFFSET :offset";
        return new Statement(sql, parameters);
    }

    private static String join(Sort sort) {
        return switch (sort) {
            case CATEGORY_ASC, CATEGORY_DESC -> JOIN_CATEGORIES;
            default -> "";
        };
    }

    /** Ends with the id, so that no transaction is on two pages or on none. */
    private static String orderBy(Sort sort) {
        return switch (sort) {
            case DATE_ASC -> "t.date, t.id";
            case DATE_DESC -> "t.date DESC, t.id DESC";
            case AMOUNT_ASC -> "t.amount_minor, t.id";
            case AMOUNT_DESC -> "t.amount_minor DESC, t.id DESC";
            // An income and an expense category can have the same name.
            case CATEGORY_ASC -> "lower(c.name), t.kind, t.id";
            case CATEGORY_DESC -> "lower(c.name) DESC, t.kind DESC, t.id DESC";
            case KIND_ASC -> "t.kind, t.id";
            case KIND_DESC -> "t.kind DESC, t.id DESC";
        };
    }

    private static Statement where(UUID userId, TransactionSelection filter) {
        StringBuilder sql = new StringBuilder(" WHERE t.user_id = :userId AND t.deleted_at IS NULL");
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("userId", userId);
        Kind kind = filter.kind();
        if (kind != null) {
            sql.append(" AND t.kind = :kind");
            parameters.put("kind", kind.apiValue());
        }
        if (!filter.categoryIds().isEmpty()) {
            sql.append(" AND t.category_id IN (:categoryIds)");
            parameters.put("categoryIds", filter.categoryIds());
        }
        LocalDate from = filter.dateFrom();
        if (from != null) {
            sql.append(" AND t.date >= :dateFrom");
            parameters.put("dateFrom", from);
        }
        LocalDate to = filter.dateTo();
        if (to != null) {
            sql.append(" AND t.date <= :dateTo");
            parameters.put("dateTo", to);
        }
        if (!filter.text().isEmpty()) {
            sql.append(" AND t.note ILIKE :pattern");
            parameters.put("pattern", "%" + escapeLike(filter.text()) + "%");
        }
        return new Statement(sql.toString(), parameters);
    }

    /** Backslash is the default escape character of LIKE, so it has to be escaped first. */
    private static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static Row toRow(ResultSet row) throws SQLException {
        return new Row(
                row.getObject("id", UUID.class),
                Kind.fromApiValue(row.getString("kind")),
                AmountMinor.of(row.getLong("amount_minor")),
                CurrencyCode.of(row.getString("currency")),
                row.getString("category"),
                row.getObject("date", LocalDate.class),
                row.getString("note"));
    }

    private static Transaction toTransaction(ResultSet row, int number) throws SQLException {
        return new Transaction(
                row.getObject("id", UUID.class),
                Kind.fromApiValue(row.getString("kind")),
                row.getLong("amount_minor"),
                row.getString("currency"),
                row.getObject("category_id", UUID.class),
                row.getObject("date", LocalDate.class),
                row.getString("note"),
                row.getLong("version"));
    }
}
