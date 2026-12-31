package com.astats.budget.transfer.internal;

import com.astats.budget.shared.Kind;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** An uploaded file that was checked, and the beginning of what is in it. */
public record ImportJob(
        UUID id,
        boolean committed,
        String fileName,
        Instant expiresAt,
        Summary summary,
        List<Row> rows,
        List<ErrorAt> errors) {

    public ImportJob {
        rows = List.copyOf(rows);
        errors = List.copyOf(errors);
    }

    /** Stored as JSON for as long as the job. The numbers are explained in the contract. */
    public record Summary(
            FileFormat format,
            int valid,
            int duplicates,
            int invalid,
            int errors,
            int validWithoutCategory,
            int duplicatesWithoutCategory,
            List<NewCategory> newCategories) {

        public Summary {
            newCategories = List.copyOf(newCategories);
        }
    }

    public record NewCategory(Kind kind, String name, boolean onlyDuplicates) {}

    public record Row(
            int number,
            Kind kind,
            long amountMinor,
            String currency,
            String category,
            LocalDate date,
            String note,
            boolean duplicate,
            boolean newCategory) {}

    public record ErrorAt(int row, RowError error) {}
}
