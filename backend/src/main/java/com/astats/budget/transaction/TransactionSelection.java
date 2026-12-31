package com.astats.budget.transaction;

import com.astats.api.model.TransactionFilter;
import com.astats.budget.shared.DateRange;
import com.astats.budget.shared.Kind;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What the listed or exported transactions must have in common; null or empty leaves a condition out. One type
 * for both, so that an export can't contain more than the list shows.
 */
public record TransactionSelection(
        @Nullable Kind kind,
        List<UUID> categoryIds,
        @Nullable LocalDate dateFrom,
        @Nullable LocalDate dateTo,
        String text) {

    /**
     * Validates the dates.
     *
     * @throws com.astats.budget.shared.UnprocessableEntityException as {@link DateRange}
     */
    public TransactionSelection {
        categoryIds = List.copyOf(categoryIds);
        if (dateFrom != null) {
            DateRange.requireInRange(dateFrom);
        }
        if (dateTo != null) {
            DateRange.requireInRange(dateTo);
        }
        if (dateFrom != null && dateTo != null) {
            DateRange.of(dateFrom, dateTo);
        }
    }

    public static TransactionSelection of(TransactionFilter filter) {
        com.astats.api.model.Kind kind = filter.getKind();
        return new TransactionSelection(
                kind == null ? null : Kind.fromApiValue(kind.getValue()),
                Objects.requireNonNullElse(filter.getCategoryIds(), List.of()),
                filter.getDateFrom(),
                filter.getDateTo(),
                Objects.requireNonNullElse(filter.getText(), ""));
    }
}
