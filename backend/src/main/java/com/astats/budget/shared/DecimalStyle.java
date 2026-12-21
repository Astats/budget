package com.astats.budget.shared;

/**
 * The decimal separator of a plain decimal string. CSV import accepts {@code ,} only when the field
 * delimiter is {@code ;} (BUILD_PLAN §4.4). Grouping separators are never accepted.
 */
public enum DecimalStyle {
    DOT('.'),
    COMMA(',');

    private final char separator;

    DecimalStyle(char separator) {
        this.separator = separator;
    }

    public char separator() {
        return separator;
    }
}
