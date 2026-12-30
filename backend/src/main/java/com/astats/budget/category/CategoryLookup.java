package com.astats.budget.category;

import com.astats.budget.shared.Kind;
import java.util.Optional;
import java.util.UUID;

/**
 * What other modules may ask about the current user's categories. Both methods run in the caller's
 * transaction.
 */
public interface CategoryLookup {

    /**
     * Makes changes to the user's categories wait until the current transaction ends, so that what
     * {@link #kindOf} says is still true when it commits. Callers don't wait for each other. Call it before
     * reading anything that a category change may touch.
     */
    void holdCategories();

    /** The kind of a category; empty if it doesn't exist, is deleted, or belongs to another user. */
    Optional<Kind> kindOf(UUID categoryId);
}
