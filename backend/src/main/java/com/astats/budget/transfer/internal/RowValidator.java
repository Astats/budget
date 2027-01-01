package com.astats.budget.transfer.internal;

import com.astats.budget.shared.AmountMinor;
import com.astats.budget.shared.CurrencyCode;
import com.astats.budget.shared.DecimalStyle;
import com.astats.budget.shared.Kind;
import com.astats.budget.shared.MoneyParseException;
import com.astats.budget.shared.MoneyParser;
import com.astats.budget.transfer.internal.RowError.Code;
import com.astats.budget.transfer.internal.RowError.Column;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** Checks the cells of one row and collects everything that is wrong. Use a new one for each row. */
final class RowValidator {

    /** The longest cell (BUILD_PLAN §4.4), after an escape character was removed. Also the longest note. */
    static final int MAX_CELL = 500;

    private static final int MAX_CATEGORY_NAME = 50;

    /** The contract's rules for {@code CategoryName} and {@code Note}. */
    private static final Pattern CONTROL = Pattern.compile("[\\x00-\\x1F\\x7F]");

    private static final Pattern CONTROL_IN_NOTE = Pattern.compile("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\x7F]");

    /** {@link UUID#fromString} also accepts {@code 1-1-1-1-1}. */
    private static final Pattern ID = Pattern.compile("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");

    private final List<RowError> errors = new ArrayList<>();

    @Nullable LocalDate date(String cell, DateTimeFormatter format) {
        String text = required(Column.DATE, cell);
        if (text == null) {
            return null;
        }
        try {
            LocalDate date = LocalDate.parse(text, format);
            if (date.getYear() >= 1 && date.getYear() <= 9999) {
                return date;
            }
        } catch (DateTimeParseException e) {
            // An error like the year.
        }
        return error(Column.DATE, Code.INVALID);
    }

    @Nullable Kind kind(String cell) {
        String text = required(Column.KIND, cell);
        if (text == null) {
            return null;
        }
        try {
            return Kind.fromApiValue(text.toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return error(Column.KIND, Code.INVALID);
        }
    }

    @Nullable CurrencyCode currency(String cell) {
        String text = required(Column.CURRENCY, cell);
        if (text == null) {
            return null;
        }
        String code = text.toUpperCase(Locale.ROOT);
        return CurrencyCode.isValid(code) ? CurrencyCode.of(code) : error(Column.CURRENCY, Code.INVALID);
    }

    /** Without a valid currency nobody knows how many decimals are allowed, so only that is reported. */
    @Nullable AmountMinor amount(String cell, @Nullable CurrencyCode currency, DecimalStyle style) {
        String text = required(Column.AMOUNT, cell);
        if (text == null || currency == null) {
            return null;
        }
        try {
            return MoneyParser.parse(text, currency, style);
        } catch (MoneyParseException e) {
            return error(
                    Column.AMOUNT,
                    switch (e.reason()) {
                        case EMPTY -> Code.REQUIRED;
                        case INVALID -> Code.INVALID;
                        case NEGATIVE -> Code.NEGATIVE;
                        case ZERO -> Code.ZERO;
                        case TOO_MANY_DECIMALS -> Code.TOO_MANY_DECIMALS;
                        case TOO_LARGE -> Code.TOO_LARGE;
                    });
        }
    }

    @Nullable String category(String cell) {
        String name = required(Column.CATEGORY, cell);
        if (name == null) {
            return null;
        }
        if (name.length() > MAX_CATEGORY_NAME) {
            return error(Column.CATEGORY, Code.TOO_LONG);
        }
        return CONTROL.matcher(name).find() ? error(Column.CATEGORY, Code.INVALID) : name;
    }

    @Nullable String note(String cell) {
        if (cell.length() > MAX_CELL) {
            return error(Column.NOTE, Code.TOO_LONG);
        }
        return CONTROL_IN_NOTE.matcher(cell).find() ? error(Column.NOTE, Code.INVALID) : cell;
    }

    /** Null also if there is none, which is no error. */
    @Nullable UUID id(String cell) {
        String text = cell.trim();
        if (text.isEmpty()) {
            return null;
        }
        return ID.matcher(text).matches() ? UUID.fromString(text) : error(Column.ID, Code.INVALID);
    }

    /** Always null, for the methods above to return. */
    @SuppressWarnings("TypeParameterUnusedInFormals") // null is of every type
    <T> @Nullable T error(Column column, Code code) {
        errors.add(new RowError(column, code));
        return null;
    }

    List<RowError> errors() {
        return errors;
    }

    /** Trimmed as the contract understands it: control characters and spaces up to U+0020. */
    private @Nullable String required(Column column, String cell) {
        String text = cell.trim();
        if (text.isEmpty()) {
            return error(column, Code.REQUIRED);
        }
        return text.length() > MAX_CELL ? error(column, Code.TOO_LONG) : text;
    }
}
