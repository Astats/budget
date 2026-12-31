package com.astats.budget.transaction;

import com.astats.budget.shared.AmountMinor;
import com.astats.budget.shared.CurrencyCode;
import com.astats.budget.shared.Kind;
import java.time.LocalDate;
import java.util.BitSet;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Adds many transactions of the current user at once, for modules that read them from files. Runs in the caller's
 * transaction. Pass about a thousand at a time: every call is one statement, and those have a time limit.
 */
public interface TransactionImport {

    /** A transaction that may be stored already; {@code id} is the one it had when it was exported. */
    record Candidate(
            @Nullable UUID id, Kind kind, AmountMinor amount, CurrencyCode currency, LocalDate date, String note) {}

    /** The caller has validated everything, and the category is the user's and of this kind. */
    record NewRow(Kind kind, AmountMinor amount, CurrencyCode currency, UUID categoryId, LocalDate date, String note) {}

    /**
     * The positions of the candidates that the user already has (BUILD_PLAN §4.4): with an id, a transaction with
     * this id, also a deleted one; without, an active one with the same values. The category isn't compared.
     */
    BitSet findDuplicates(List<Candidate> candidates);

    /** Every row becomes a transaction with a new id. */
    void add(List<NewRow> rows);

    /**
     * To be called once after the last {@link #add}: counting takes longer than adding.
     *
     * @throws com.astats.budget.shared.UnprocessableEntityException {@code too-many-transactions}
     */
    void requireWithinLimit();
}
