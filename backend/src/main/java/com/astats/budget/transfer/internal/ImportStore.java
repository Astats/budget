package com.astats.budget.transfer.internal;

import com.astats.budget.category.CategoryNames.Name;
import com.astats.budget.shared.Kind;
import com.astats.budget.transfer.internal.ImportJob.Summary;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** The tables {@code import_jobs} and {@code import_rows}: files between their upload and the commit. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class ImportStore {

    enum Outcome {
        VALID,
        INVALID,
        DUPLICATE
    }

    /** What is kept of a valid row. */
    record Payload(
            @JsonSetter(nulls = Nulls.SET) @Nullable UUID id, // the API's JSON mapper refuses nulls
            Kind kind,
            long amountMinor,
            String currency,
            String category,
            LocalDate date,
            String note,
            boolean newCategory) {}

    /** Has a payload or errors. */
    record StagedRow(
            int number,
            Outcome outcome,
            @Nullable Payload payload,
            @Nullable List<RowError> errors) {}

    record Job(UUID id, boolean committed, String fileName, Instant expiresAt, Summary summary) {}

    private record RowJson(
            int number,
            Outcome outcome,
            Object payload,
            @Nullable List<RowError> errors) {}

    private static final Object NO_PAYLOAD = Map.of();

    /** Rows fetched at a time, by a cursor. */
    private static final int FETCH_SIZE = 500;

    private final JdbcClient jdbc;
    private final JsonMapper json;

    ImportStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Before its rows, which refer to it. The summary follows when all of them are known. */
    void create(UUID userId, UUID id, String fileName, Instant now, Instant expiresAt) {
        jdbc.sql("""
                        INSERT INTO import_jobs (id, user_id, status, file_name, summary, created_at, expires_at)
                        VALUES (:id, :userId, 'PREVIEWED', :fileName, '{}', :now, :expiresAt)""")
                .param("id", id)
                .param("userId", userId)
                .param("fileName", fileName)
                .param("now", now.atOffset(ZoneOffset.UTC))
                .param("expiresAt", expiresAt.atOffset(ZoneOffset.UTC))
                .update();
    }

    void setSummary(UUID userId, UUID id, Summary summary) {
        jdbc.sql("UPDATE import_jobs SET summary = CAST(:summary AS jsonb) WHERE user_id = :userId AND id = :id")
                .param("summary", json.writeValueAsString(summary))
                .param("userId", userId)
                .param("id", id)
                .update();
    }

    void addRows(UUID userId, UUID jobId, List<StagedRow> rows) {
        List<RowJson> values = rows.stream()
                .map(row -> new RowJson(
                        row.number(), row.outcome(), row.payload() == null ? NO_PAYLOAD : row.payload(), row.errors()))
                .toList();
        jdbc.sql("""
                        INSERT INTO import_rows (job_id, row_no, user_id, payload, outcome, errors)
                        SELECT :jobId, r.number, :userId, r.payload, r.outcome, r.errors
                        FROM jsonb_to_recordset(CAST(:rows AS jsonb)) AS r (
                            number integer, outcome text, payload jsonb, errors jsonb)""")
                .param("jobId", jobId)
                .param("userId", userId)
                .param("rows", json.writeValueAsString(values))
                .update();
    }

    Optional<Job> find(UUID userId, UUID id, Instant now) {
        return jdbc.sql("""
                        SELECT id, status, file_name, expires_at, summary::text AS summary FROM import_jobs
                        WHERE user_id = :userId AND id = :id AND expires_at > :now""")
                .param("userId", userId)
                .param("id", id)
                .param("now", now.atOffset(ZoneOffset.UTC))
                .query((row, number) -> new Job(
                        row.getObject("id", UUID.class),
                        "COMMITTED".equals(row.getString("status")),
                        row.getString("file_name"),
                        row.getTimestamp("expires_at").toInstant(),
                        json.readValue(row.getString("summary"), Summary.class)))
                .optional();
    }

    /** Makes other commits of the user wait until this transaction ends, also those of other jobs. */
    void lockJobs(UUID userId) {
        allowLongStatements(); // we may be the one who waits
        jdbc.sql("SELECT id FROM import_jobs WHERE user_id = :userId ORDER BY id FOR UPDATE")
                .param("userId", userId)
                .query(UUID.class)
                .list();
    }

    /** The next rows after {@code after} with one of the outcomes, in the order of the file. */
    List<StagedRow> rows(UUID userId, UUID jobId, List<Outcome> outcomes, int after, int limit) {
        return jdbc.sql("""
                        SELECT row_no, outcome, payload::text AS payload, errors::text AS errors FROM import_rows
                        WHERE user_id = :userId AND job_id = :jobId AND outcome IN (:outcomes) AND row_no > :after
                        ORDER BY row_no LIMIT :limit""")
                .param("userId", userId)
                .param("jobId", jobId)
                .param("outcomes", outcomes.stream().map(Outcome::name).toList())
                .param("after", after)
                .param("limit", limit)
                .query((row, number) -> toRow(row))
                .list();
    }

    /** All rows with errors. Only a few are in memory at any time. */
    void forEachInvalid(UUID userId, UUID jobId, Consumer<StagedRow> action) {
        jdbc.sql("""
                        SELECT row_no, outcome, payload::text AS payload, errors::text AS errors FROM import_rows
                        WHERE user_id = :userId AND job_id = :jobId AND outcome = 'INVALID' ORDER BY row_no""")
                .withFetchSize(FETCH_SIZE)
                .param("userId", userId)
                .param("jobId", jobId)
                .query((ResultSet row) -> action.accept(toRow(row)));
    }

    void markDuplicates(UUID userId, UUID jobId, List<Integer> numbers) {
        jdbc.sql("""
                        UPDATE import_rows SET outcome = 'DUPLICATE'
                        WHERE user_id = :userId AND job_id = :jobId AND row_no IN (:numbers)""")
                .param("userId", userId)
                .param("jobId", jobId)
                .param("numbers", numbers)
                .update();
    }

    int count(UUID userId, UUID jobId, Outcome outcome) {
        return jdbc.sql("""
                        SELECT count(*) FROM import_rows
                        WHERE user_id = :userId AND job_id = :jobId AND outcome = :outcome""")
                .param("userId", userId)
                .param("jobId", jobId)
                .param("outcome", outcome.name())
                .query(Integer.class)
                .single();
    }

    /** In the order of the file: of several spellings, the first is the one that a new category gets. */
    List<Name> categoryNames(UUID userId, UUID jobId, List<Outcome> outcomes) {
        return jdbc.sql("""
                        SELECT payload->>'kind' AS kind, payload->>'category' AS name FROM import_rows
                        WHERE user_id = :userId AND job_id = :jobId AND outcome IN (:outcomes)
                        GROUP BY 1, 2 ORDER BY min(row_no)""")
                .param("userId", userId)
                .param("jobId", jobId)
                .param("outcomes", outcomes.stream().map(Outcome::name).toList())
                .query((row, number) -> new Name(Kind.valueOf(row.getString("kind")), row.getString("name")))
                .list();
    }

    /** The rows are transactions now. Those with errors stay, so that the user can still look at them. */
    void setCommitted(UUID userId, UUID jobId) {
        jdbc.sql("DELETE FROM import_rows WHERE user_id = :userId AND job_id = :jobId AND outcome <> 'INVALID'")
                .param("userId", userId)
                .param("jobId", jobId)
                .update();
        jdbc.sql("UPDATE import_jobs SET status = 'COMMITTED' WHERE user_id = :userId AND id = :jobId")
                .param("userId", userId)
                .param("jobId", jobId)
                .update();
    }

    /** With its rows. False if there was none. */
    boolean delete(UUID userId, UUID id, Instant now) {
        return jdbc.sql("DELETE FROM import_jobs WHERE user_id = :userId AND id = :id AND expires_at > :now")
                        .param("userId", userId)
                        .param("id", id)
                        .param("now", now.atOffset(ZoneOffset.UTC))
                        .update()
                > 0;
    }

    /** Without a current user, those of all users (V6__purge_expired_imports.sql). */
    int deleteExpired(Instant now) {
        allowLongStatements(); // 50,000 rows per job, and many jobs after a time without the app
        return jdbc.sql("DELETE FROM import_jobs WHERE expires_at < :now")
                .param("now", now.atOffset(ZoneOffset.UTC))
                .update();
    }

    private void allowLongStatements() {
        jdbc.sql("SET LOCAL statement_timeout = '60s'").update();
    }

    private StagedRow toRow(ResultSet row) throws SQLException {
        Outcome outcome = Outcome.valueOf(row.getString("outcome"));
        boolean invalid = outcome == Outcome.INVALID;
        return new StagedRow(
                row.getInt("row_no"),
                outcome,
                invalid ? null : json.readValue(row.getString("payload"), Payload.class),
                invalid ? Arrays.asList(json.readValue(row.getString("errors"), RowError[].class)) : null);
    }
}
