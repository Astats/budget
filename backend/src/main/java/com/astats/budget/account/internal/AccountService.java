package com.astats.budget.account.internal;

import com.astats.budget.account.AuditEvent;
import com.astats.budget.shared.CurrentUser;
import io.micrometer.observation.annotation.Observed;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The signed-in user's own account. */
@Service
@Observed
public class AccountService {

    public record Profile(
            UUID id, @Nullable String displayName, @Nullable String email) {}

    private final UserRepository users;
    private final CurrentUser currentUser;
    private final AuditLog audit;
    private final JdbcClient jdbc;

    AccountService(UserRepository users, CurrentUser currentUser, AuditLog audit, JdbcClient jdbc) {
        this.users = users;
        this.currentUser = currentUser;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    /** Empty if the account was deleted while this request was on its way. */
    @Transactional(readOnly = true)
    public Optional<Profile> profile() {
        return users.findById(currentUser.requireId())
                .map(user -> new Profile(user.id(), user.displayName(), user.email()));
    }

    /**
     * Deletes the user, all their data and all their sessions, in one transaction. Foreign keys with
     * {@code ON DELETE CASCADE} remove the data of every module, so a new table can't be forgotten: it
     * needs the foreign key anyway. Audit entries stay, without the user id.
     */
    @Transactional
    public void deleteAccount() {
        UUID userId = currentUser.requireId();
        // Up to 1,000,000 transactions go in one statement; the usual limit is 5 s.
        jdbc.sql("SET LOCAL statement_timeout = '60s'").update();
        // Spring Session's own API would use a separate transaction. principal_name is the user id
        // (SignedInUser.getName).
        jdbc.sql("DELETE FROM spring_session WHERE principal_name = :name")
                .param("name", userId.toString())
                .update();
        jdbc.sql("DELETE FROM users WHERE id = :id").param("id", userId).update();
        audit.recordWithoutUser(AuditEvent.ACCOUNT_DELETED, Map.of());
    }
}
