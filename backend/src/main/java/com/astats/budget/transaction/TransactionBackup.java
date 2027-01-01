package com.astats.budget.transaction;

import com.astats.budget.shared.AmountMinor;
import com.astats.budget.shared.CurrencyCode;
import com.astats.budget.shared.Kind;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/**
 * All of the current user's transactions, for the module that exports and restores accounts. Runs in the caller's
 * transaction. As with {@link TransactionImport}, pass about a thousand at a time, and check the limit there at the end.
 */
public interface TransactionBackup {

    /** A transaction with everything that is stored of it. To restore it, the category must be the user's and of this kind. */
    record Stored(
            UUID id,
            Kind kind,
            AmountMinor amount,
            CurrencyCode currency,
            UUID categoryId,
            LocalDate date,
            String note,
            Instant createdAt,
            Instant updatedAt,
            @Nullable Instant deletedAt) {}

    record Merged(int added, int updated) {}

    /** Also the deleted ones, the newest first. Only a few are in memory at any time. */
    void forEach(Consumer<Stored> action);

    /** Like any other deletion, it can be undone. */
    void deleteAll();

    /** Adds all with new ids. */
    void add(List<Stored> transactions);

    /** Of a transaction that the user has (by id), the newer version wins. All others are added with new ids. */
    Merged merge(List<Stored> transactions);
}
