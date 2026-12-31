package com.astats.budget.account.internal;

import com.astats.budget.account.AuditEvent;
import com.astats.budget.account.AuditTrail;
import com.astats.budget.shared.CurrentUser;
import com.astats.budget.shared.IdGenerator;
import com.astats.budget.shared.web.RequestIdFilter;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Append-only record of security-relevant events (SECURITY.md T13). Joins the caller's transaction, so
 * an event is recorded exactly when what it describes happened. Never pass amounts, notes, names,
 * tokens or e-mail addresses as details.
 */
@Service
public class AuditLog implements AuditTrail {

    private final JdbcClient jdbc;
    private final IdGenerator ids;
    private final Clock clock;
    private final CurrentUser currentUser;
    private final JsonMapper json;

    AuditLog(JdbcClient jdbc, IdGenerator ids, Clock clock, CurrentUser currentUser, JsonMapper json) {
        this.jdbc = jdbc;
        this.ids = ids;
        this.clock = clock;
        this.currentUser = currentUser;
        this.json = json;
    }

    @Override
    @Transactional
    public void record(AuditEvent event) {
        insert(currentUser.requireId(), event, Map.of());
    }

    /** Records an event that must not, or can't, name a user. */
    @Transactional
    public void recordWithoutUser(AuditEvent event, Map<String, String> details) {
        insert(null, event, details);
    }

    private void insert(@Nullable UUID userId, AuditEvent event, Map<String, String> details) {
        jdbc.sql("""
                        INSERT INTO audit_log (id, user_id, event, at, request_id, details)
                        VALUES (:id, :userId, :event, :at, :requestId, CAST(:details AS jsonb))""")
                .param("id", ids.newId())
                .param("userId", userId)
                .param("event", event.name())
                .param("at", OffsetDateTime.now(clock))
                .param("requestId", MDC.get(RequestIdFilter.MDC_KEY))
                .param("details", json.writeValueAsString(details))
                .update();
    }
}
