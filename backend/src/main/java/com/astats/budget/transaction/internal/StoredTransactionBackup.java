package com.astats.budget.transaction.internal;

import com.astats.budget.shared.AmountMinor;
import com.astats.budget.shared.CurrencyCode;
import com.astats.budget.shared.CurrentUser;
import com.astats.budget.shared.IdGenerator;
import com.astats.budget.shared.Kind;
import com.astats.budget.transaction.TransactionBackup;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Sends many rows as one JSON parameter, as {@link BulkTransactions} does. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class StoredTransactionBackup implements TransactionBackup {

    /** Rows fetched at a time, by a cursor. */
    private static final int FETCH_SIZE = 500;

    /** The names are those of the columns in the statement below. {@code match} is null if the row can't be known. */
    private record RowJson(
            @Nullable UUID match,
            UUID id,
            String kind,
            long amount,
            String currency,
            UUID category,
            LocalDate date,
            String note,
            Instant created,
            Instant updated,
            @Nullable Instant deleted) {}

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final CurrentUser currentUser;
    private final IdGenerator ids;
    private final Clock clock;

    StoredTransactionBackup(JdbcClient jdbc, JsonMapper json, CurrentUser currentUser, IdGenerator ids, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.currentUser = currentUser;
        this.ids = ids;
        this.clock = clock;
    }

    @Override
    public void forEach(Consumer<Stored> action) {
        jdbc.sql("""
                        SELECT id, kind, amount_minor, currency, category_id, date, note, created_at, updated_at, deleted_at
                        FROM transactions WHERE user_id = :userId ORDER BY date DESC, id DESC""")
                .withFetchSize(FETCH_SIZE)
                .param("userId", currentUser.requireId())
                .query((ResultSet row) -> action.accept(toStored(row)));
    }

    @Override
    public void deleteAll() {
        jdbc.sql("""
                        UPDATE transactions SET deleted_at = :now, updated_at = :now, version = version + 1
                        WHERE user_id = :userId AND deleted_at IS NULL""")
                .param("now", clock.instant().atOffset(ZoneOffset.UTC))
                .param("userId", currentUser.requireId())
                .update();
    }

    @Override
    public void add(List<Stored> transactions) {
        store(transactions.stream().map(row -> toJson(row, null)).toList());
    }

    @Override
    public Merged merge(List<Stored> transactions) {
        return store(transactions.stream().map(row -> toJson(row, row.id())).toList());
    }

    /** All parts of the statement see the table as it was before: a row that was just added isn't known. */
    private Merged store(List<RowJson> rows) {
        return jdbc.sql("""
                        WITH incoming AS (
                            SELECT * FROM jsonb_to_recordset(CAST(:rows AS jsonb)) AS r (
                                match uuid, id uuid, kind text, amount bigint, currency char(3), category uuid, date date,
                                note text, created timestamptz, updated timestamptz, deleted timestamptz)),
                        known AS (
                            SELECT t.id FROM incoming r JOIN transactions t ON t.id = r.match WHERE t.user_id = :userId),
                        updated AS (
                            UPDATE transactions t
                            SET kind = r.kind, amount_minor = r.amount, currency = r.currency, category_id = r.category,
                                date = r.date, note = r.note, updated_at = r.updated, deleted_at = r.deleted,
                                version = t.version + 1
                            FROM incoming r
                            WHERE t.user_id = :userId AND t.id = r.match AND r.updated > t.updated_at
                            RETURNING t.id),
                        added AS (
                            INSERT INTO transactions (id, user_id, kind, amount_minor, currency, category_id, date, note,
                                created_at, updated_at, deleted_at)
                            SELECT r.id, :userId, r.kind, r.amount, r.currency, r.category, r.date, r.note,
                                r.created, r.updated, r.deleted
                            FROM incoming r WHERE NOT EXISTS (SELECT FROM known WHERE known.id = r.match)
                            RETURNING id)
                        SELECT (SELECT count(*) FROM added) AS added, (SELECT count(*) FROM updated) AS updated""")
                .param("rows", json.writeValueAsString(rows))
                .param("userId", currentUser.requireId())
                .query((row, number) -> new Merged(row.getInt("added"), row.getInt("updated")))
                .single();
    }

    private RowJson toJson(Stored row, @Nullable UUID match) {
        return new RowJson(
                match,
                ids.newId(),
                row.kind().apiValue(),
                row.amount().value(),
                row.currency().code(),
                row.categoryId(),
                row.date(),
                row.note(),
                row.createdAt(),
                row.updatedAt(),
                row.deletedAt());
    }

    private static Stored toStored(ResultSet row) throws SQLException {
        OffsetDateTime deletedAt = row.getObject("deleted_at", OffsetDateTime.class);
        return new Stored(
                row.getObject("id", UUID.class),
                Kind.fromApiValue(row.getString("kind")),
                AmountMinor.of(row.getLong("amount_minor")),
                CurrencyCode.of(row.getString("currency")),
                row.getObject("category_id", UUID.class),
                row.getObject("date", LocalDate.class),
                row.getString("note"),
                row.getObject("created_at", OffsetDateTime.class).toInstant(),
                row.getObject("updated_at", OffsetDateTime.class).toInstant(),
                deletedAt == null ? null : deletedAt.toInstant());
    }
}
