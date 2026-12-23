package com.astats.budget.transaction.internal;

import com.astats.budget.category.CategoryUsage;
import com.astats.budget.shared.CurrentUser;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Bulk statements, so moving many transactions doesn't load them. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class TransactionCategoryUsage implements CategoryUsage {

    private final JdbcClient jdbc;
    private final CurrentUser currentUser;
    private final Clock clock;

    TransactionCategoryUsage(JdbcClient jdbc, CurrentUser currentUser, Clock clock) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
        this.clock = clock;
    }

    @Override
    public boolean isInUse(UUID categoryId) {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT FROM transactions
                            WHERE user_id = :userId AND category_id = :categoryId AND deleted_at IS NULL)""")
                .param("userId", currentUser.requireId())
                .param("categoryId", categoryId)
                .query(Boolean.class)
                .single();
    }

    @Override
    public int moveTransactions(UUID fromCategoryId, UUID toCategoryId) {
        return jdbc.sql("""
                        WITH moved AS (
                            UPDATE transactions
                            SET category_id = :target, version = version + 1, updated_at = :now
                            WHERE user_id = :userId AND category_id = :source
                            RETURNING deleted_at)
                        SELECT count(*) FROM moved WHERE deleted_at IS NULL""")
                .param("target", toCategoryId)
                .param("now", clock.instant().atOffset(ZoneOffset.UTC))
                .param("userId", currentUser.requireId())
                .param("source", fromCategoryId)
                .query(Integer.class)
                .single();
    }
}
