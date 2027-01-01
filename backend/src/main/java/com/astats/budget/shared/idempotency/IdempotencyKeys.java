package com.astats.budget.shared.idempotency;

import com.astats.budget.shared.ConflictException;
import com.astats.budget.shared.CurrentUser;
import com.astats.budget.shared.UnprocessableEntityException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lets a client repeat a request without repeating its effect (AD11, ADR 0011).
 *
 * <p>The key is stored in the same database transaction as the effect: both are committed or neither
 * is. So a failed request leaves no key behind, and nobody ever sees a key without its result.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class IdempotencyKeys {

    static final Duration LIFETIME = Duration.ofHours(24);

    /** The SQL state after {@code lock_timeout}. */
    private static final String LOCK_NOT_AVAILABLE = "55P03";

    private record Stored(String requestHash, String result) {}

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final CurrentUser currentUser;
    private final Clock clock;

    IdempotencyKeys(JdbcClient jdbc, JsonMapper json, CurrentUser currentUser, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.currentUser = currentUser;
        this.clock = clock;
    }

    /**
     * Runs {@code work}, or returns what it returned when the current user first used {@code key}.
     *
     * @param operation tells apart requests of different operations with the same content
     * @param request everything that defines the request; must be serializable to JSON, as the result
     * @param status the HTTP status of the successful answer
     */
    public <T> T once(UUID key, String operation, Object request, int status, Class<T> resultType, Supplier<T> work) {
        UUID userId = currentUser.requireId();
        String hash = sha256(operation + json.writeValueAsString(request));
        deleteExpired(userId);
        if (!claim(userId, key, hash)) {
            Stored stored = find(userId, key);
            if (!stored.requestHash().equals(hash)) {
                throw new UnprocessableEntityException("idempotency-key-reused");
            }
            return json.readValue(stored.result(), resultType);
        }
        T result = work.get();
        jdbc.sql("""
                        UPDATE idempotency_keys SET status = :status, response_body = CAST(:result AS jsonb)
                        WHERE user_id = :userId AND key = :key""")
                .param("status", status)
                .param("result", json.writeValueAsString(result))
                .param("userId", userId)
                .param("key", key)
                .update();
        return result;
    }

    /**
     * Only the user's own, because row-level security hides the others from the app. Skips rows that a
     * simultaneous request is deleting.
     */
    private void deleteExpired(UUID userId) {
        jdbc.sql("""
                        DELETE FROM idempotency_keys WHERE user_id = :userId AND key IN (
                            SELECT key FROM idempotency_keys
                            WHERE user_id = :userId AND created_at < :expired
                            FOR UPDATE SKIP LOCKED)""")
                .param("userId", userId)
                .param("expired", clock.instant().minus(LIFETIME).atOffset(ZoneOffset.UTC))
                .update();
    }

    /**
     * Inserts the key; false if it is already there. While another transaction has inserted the same key
     * but not finished, Postgres makes us wait for its outcome, and we limit how long.
     */
    private boolean claim(UUID userId, UUID key, String hash) {
        jdbc.sql("SET LOCAL lock_timeout = '2s'").update();
        int inserted;
        try {
            inserted = jdbc.sql("""
                            INSERT INTO idempotency_keys (user_id, key, request_hash, created_at)
                            VALUES (:userId, :key, :hash, :now)
                            ON CONFLICT DO NOTHING""")
                    .param("userId", userId)
                    .param("key", key)
                    .param("hash", hash)
                    .param("now", clock.instant().atOffset(ZoneOffset.UTC))
                    .update();
        } catch (UncategorizedSQLException e) { // Spring has no exception of its own for this state
            if (e.getCause() instanceof SQLException cause && LOCK_NOT_AVAILABLE.equals(cause.getSQLState())) {
                throw new ConflictException("idempotency-in-progress");
            }
            throw e;
        }
        jdbc.sql("SET LOCAL lock_timeout = DEFAULT").update();
        return inserted == 1;
    }

    private Stored find(UUID userId, UUID key) {
        return jdbc.sql("""
                        SELECT request_hash, response_body::text AS result FROM idempotency_keys
                        WHERE user_id = :userId AND key = :key""")
                .param("userId", userId)
                .param("key", key)
                .query(Stored.class)
                .single();
    }

    private static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("every Java platform has SHA-256", impossible);
        }
    }
}
