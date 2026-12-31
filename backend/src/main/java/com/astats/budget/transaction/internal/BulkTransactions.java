package com.astats.budget.transaction.internal;

import com.astats.budget.shared.CurrentUser;
import com.astats.budget.shared.IdGenerator;
import com.astats.budget.shared.UnprocessableEntityException;
import com.astats.budget.transaction.TransactionImport;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.BitSet;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Sends many rows as one JSON parameter, which Postgres takes apart: one round trip instead of one per row. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class BulkTransactions implements TransactionImport {

    /** The names are those of the columns in the statements below. */
    private record CandidateJson(
            int position, @Nullable UUID id, String kind, long amount, String currency, LocalDate date, String note) {}

    private record RowJson(
            UUID id, String kind, long amount, String currency, UUID category, LocalDate date, String note) {}

    private final TransactionRepository transactions;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final CurrentUser currentUser;
    private final IdGenerator ids;
    private final Clock clock;

    BulkTransactions(
            TransactionRepository transactions,
            JdbcClient jdbc,
            JsonMapper json,
            CurrentUser currentUser,
            IdGenerator ids,
            Clock clock) {
        this.transactions = transactions;
        this.jdbc = jdbc;
        this.json = json;
        this.currentUser = currentUser;
        this.ids = ids;
        this.clock = clock;
    }

    /** Joins instead of EXISTS, so that Postgres can choose how: many transactions may be on the same day. */
    @Override
    public BitSet findDuplicates(List<Candidate> candidates) {
        List<CandidateJson> values = IntStream.range(0, candidates.size())
                .mapToObj(position -> toJson(position, candidates.get(position)))
                .toList();
        BitSet duplicates = new BitSet(candidates.size());
        jdbc.sql("""
                        WITH candidates AS (
                            SELECT * FROM jsonb_to_recordset(CAST(:candidates AS jsonb)) AS c (
                                position integer, id uuid, kind text, amount bigint, currency char(3), date date,
                                note text))
                        SELECT c.position FROM candidates c
                        JOIN transactions t ON t.id = c.id
                        WHERE t.user_id = :userId
                        UNION
                        SELECT c.position FROM candidates c
                        JOIN transactions t ON t.date = c.date AND t.kind = c.kind AND t.amount_minor = c.amount
                            AND t.currency = c.currency AND t.note = c.note
                        WHERE c.id IS NULL AND t.user_id = :userId AND t.deleted_at IS NULL""")
                .param("candidates", json.writeValueAsString(values))
                .param("userId", currentUser.requireId())
                .query(row -> {
                    duplicates.set(row.getInt("position"));
                });
        return duplicates;
    }

    @Override
    public void add(List<NewRow> rows) {
        List<RowJson> values = rows.stream().map(this::toJson).toList();
        jdbc.sql("""
                        INSERT INTO transactions (id, user_id, kind, amount_minor, currency, category_id, date, note,
                            created_at, updated_at)
                        SELECT r.id, :userId, r.kind, r.amount, r.currency, r.category, r.date, r.note, :now, :now
                        FROM jsonb_to_recordset(CAST(:rows AS jsonb)) AS r (
                            id uuid, kind text, amount bigint, currency char(3), category uuid, date date, note text)""")
                .param("userId", currentUser.requireId())
                .param("now", clock.instant().atOffset(ZoneOffset.UTC))
                .param("rows", json.writeValueAsString(values))
                .update();
    }

    @Override
    public void requireWithinLimit() {
        if (transactions.hasMoreThan(TransactionService.MAX_TRANSACTIONS, currentUser.requireId())) {
            throw new UnprocessableEntityException("too-many-transactions");
        }
    }

    private static CandidateJson toJson(int position, Candidate candidate) {
        return new CandidateJson(
                position,
                candidate.id(),
                candidate.kind().apiValue(),
                candidate.amount().value(),
                candidate.currency().code(),
                candidate.date(),
                candidate.note());
    }

    private RowJson toJson(NewRow row) {
        return new RowJson(
                ids.newId(),
                row.kind().apiValue(),
                row.amount().value(),
                row.currency().code(),
                row.categoryId(),
                row.date(),
                row.note());
    }
}
