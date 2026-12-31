package com.astats.budget.transfer.internal;

import com.astats.budget.shared.AmountMinor;
import com.astats.budget.shared.CurrencyCode;
import com.astats.budget.shared.Kind;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A row of a file, the same for all formats. {@code number} is what a spreadsheet shows; the first row, with the
 * names of the columns, is 1.
 */
sealed interface FileRow {

    int number();

    record Valid(
            int number,
            @Nullable UUID id,
            Kind kind,
            AmountMinor amount,
            CurrencyCode currency,
            String category,
            LocalDate date,
            String note)
            implements FileRow {}

    /** Has every error of the row, not only the first. */
    record Invalid(int number, List<RowError> errors) implements FileRow {

        public Invalid {
            errors = List.copyOf(errors);
        }
    }
}
