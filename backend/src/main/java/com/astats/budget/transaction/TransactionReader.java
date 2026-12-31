package com.astats.budget.transaction;

import com.astats.budget.shared.AmountMinor;
import com.astats.budget.shared.CurrencyCode;
import com.astats.budget.shared.Kind;
import java.time.LocalDate;
import java.util.UUID;
import java.util.function.Consumer;

/** Reads any number of the current user's transactions, for modules that pass them on. */
public interface TransactionReader {

    /** A transaction with its category's name instead of the id. */
    record Row(
            UUID id,
            Kind kind,
            AmountMinor amount,
            CurrencyCode currency,
            String category,
            LocalDate date,
            String note) {}

    /**
     * Calls {@code action} for each selected transaction, the newest first, as they all were at one moment.
     * Holds a database connection until the last call returns.
     */
    void forEach(TransactionSelection selection, Consumer<Row> action);
}
