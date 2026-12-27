package com.astats.budget.category;

import java.util.UUID;

/**
 * What categories need to know about the transactions that use them. The transaction module implements
 * it, because it depends on this module and not the other way round (ADR 0010). Both methods run in the
 * caller's transaction, for the current user.
 */
public interface CategoryUsage {

    /** Whether any transaction that isn't deleted has this category. */
    boolean isInUse(UUID categoryId);

    /**
     * Moves all transactions, including deleted ones, so that undoing a deletion later doesn't bring
     * back a transaction in the old category.
     *
     * @return how many of them aren't deleted
     */
    int moveTransactions(UUID fromCategoryId, UUID toCategoryId);
}
