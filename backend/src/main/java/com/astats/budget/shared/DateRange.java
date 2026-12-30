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
     * @throws UnprocessableEntityException {@code date-out-of-range}, {@code date-range-reversed} or
     *     {@code date-range-too-long}
     */
    public DateRange {
        requireInRange(from);
        requireInRange(to);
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

    /**
     * Java also reads years such as -0001 and +12026, which aren't {@code YYYY} (BUILD_PLAN §4.2).
     *
     * @throws UnprocessableEntityException {@code date-out-of-range}
     */
    public static void requireInRange(LocalDate date) {
        if (date.getYear() < 1 || date.getYear() > 9999) {
            throw new UnprocessableEntityException("date-out-of-range");
        }
    }

    public boolean contains(LocalDate date) {
        return !date.isBefore(from) && !date.isAfter(to);
    }
}
