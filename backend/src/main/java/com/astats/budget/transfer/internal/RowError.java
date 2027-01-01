package com.astats.budget.transfer.internal;

/** What is wrong with one cell, or with the whole row. The names are stored: rename neither. */
public record RowError(Column column, Code code) {

    /** The columns of our own format, in its order. */
    public enum Column {
        DATE,
        KIND,
        AMOUNT,
        CURRENCY,
        CATEGORY,
        NOTE,
        ID,
        ROW;

        public String apiValue() {
            return RowError.apiValue(this);
        }
    }

    public enum Code {
        REQUIRED,
        INVALID,
        TOO_LONG,
        NEGATIVE,
        ZERO,
        TOO_MANY_DECIMALS,
        TOO_LARGE,
        TOO_MANY_CELLS;

        public String apiValue() {
            return RowError.apiValue(this);
        }
    }

    private static String apiValue(Enum<?> value) {
        return value.name().toLowerCase(java.util.Locale.ROOT).replace('_', '-');
    }
}
