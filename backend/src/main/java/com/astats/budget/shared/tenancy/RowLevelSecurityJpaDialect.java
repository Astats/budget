package com.astats.budget.shared.tenancy;

import com.astats.budget.shared.CurrentUser;
import jakarta.persistence.EntityManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.UUID;
import org.hibernate.Session;
import org.springframework.orm.jpa.vendor.HibernateJpaDialect;
import org.springframework.transaction.TransactionDefinition;

/**
 * Sets {@code app.user_id}, which the row-level security policies read (V5__rls.sql), as the first
 * statement of every transaction.
 *
 * <p>Spring's transaction manager calls this for every transaction it starts, so JPA and {@code
 * JdbcClient} code are both covered and nobody has to remember an annotation. If it fails, the
 * transaction manager rolls back and returns the connection (ADR 0008).
 *
 * <p>The setting is transaction-local ({@code is_local = true}): Postgres drops it on commit or
 * rollback, so it can't leak to the next user of a pooled connection. Without a user, or outside a
 * transaction, it is not set and the policies hide every row.
 */
class RowLevelSecurityJpaDialect extends HibernateJpaDialect {

    private static final long serialVersionUID = 1L;

    private final transient CurrentUser currentUser;

    RowLevelSecurityJpaDialect(CurrentUser currentUser) {
        this.currentUser = currentUser;
    }

    @Override
    public Object beginTransaction(EntityManager entityManager, TransactionDefinition definition) throws SQLException {
        Object transactionData = super.beginTransaction(entityManager, definition);
        currentUser.id().ifPresent(userId -> setUser(entityManager, userId));
        return transactionData;
    }

    private static void setUser(EntityManager entityManager, UUID userId) {
        entityManager.unwrap(Session.class).doWork(connection -> {
            try (PreparedStatement statement =
                    connection.prepareStatement("SELECT set_config('app.user_id', ?, true)")) {
                statement.setString(1, userId.toString());
                statement.execute();
            }
        });
    }
}
