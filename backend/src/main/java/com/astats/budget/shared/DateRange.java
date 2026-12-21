package com.astats.budget.shared;

import java.time.LocalDate;
import java.time.Period;

/**
 * An inclusive range of calendar dates, {@code from} to {@code to}, spanning at most ten years
 * (BUILD_PLAN §4.2): {@code 2016-01-01..2025-12-31} is the longest range starting on 2016-01-01.
 */
public record DateRange(LocalDate from, LocalDate to) {

    public static final Period MAX_SPAN = Period.ofYears(10);

    /**
     * Validates the range.
     *
     * @throws UnprocessableEntityException {@code date-range-reversed} or {@code date-range-too-long}
     */
    public DateRange {
        if (to.isBefore(from)) {
            throw new UnprocessableEntityException("date-range-reversed");
        }
        if (!to.isBefore(from.plus(MAX_SPAN))) {
            throw new UnprocessableEntityException("date-range-too-long");
        }
    }

    public static DateRange of(LocalDate from, LocalDate to) {
        return new DateRange(from, to);
    }

    public boolean contains(LocalDate date) {
        return !date.isBefore(from) && !date.isAfter(to);
    }
}
