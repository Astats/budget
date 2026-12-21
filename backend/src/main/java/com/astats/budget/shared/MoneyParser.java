package com.astats.budget.shared;

import com.astats.budget.shared.MoneyParseException.Reason;
import java.math.BigDecimal;

/**
 * Parses plain decimal strings ({@code "1234.56"}, {@code "1234,56"}, {@code ".5"}) into minor
 * units, exactly (AD9): no floating point, no rounding, no grouping separators, no exponents.
 */
public final class MoneyParser {

    /** Longer inputs are rejected before any parsing work (10^13 needs at most 18 characters). */
    static final int MAX_LENGTH = 64;

    private static final BigDecimal MAX = BigDecimal.valueOf(AmountMinor.MAX);

    private MoneyParser() {}

    /**
     * Parses {@code decimal} written with {@code style} into minor units of {@code currency}.
     *
     * @throws MoneyParseException if {@code decimal} is not a positive amount of at most
     *     {@code currency.fractionDigits()} decimals and at most {@link AmountMinor#MAX} minor units
     */
    public static AmountMinor parse(String decimal, CurrencyCode currency, DecimalStyle style) {
        String s = decimal.strip();
        if (s.isEmpty()) {
            throw new MoneyParseException(Reason.EMPTY);
        }
        if (s.length() > MAX_LENGTH) {
            throw new MoneyParseException(Reason.INVALID);
        }
        if (s.charAt(0) == '-' || s.charAt(0) == '(') {
            throw new MoneyParseException(Reason.NEGATIVE);
        }
        int separator = s.indexOf(style.separator());
        String integerDigits = separator < 0 ? s : s.substring(0, separator);
        String fractionDigits = separator < 0 ? null : s.substring(separator + 1);
        if (!isAsciiDigits(integerDigits) || (fractionDigits != null && !isAsciiDigits(fractionDigits))) {
            throw new MoneyParseException(Reason.INVALID);
        }
        // Both sides of the separator may not be empty ("." or "5." or ""), but ".5" is fine.
        if (integerDigits.isEmpty() && (fractionDigits == null || fractionDigits.isEmpty())) {
            throw new MoneyParseException(Reason.INVALID);
        }
        if (fractionDigits != null && fractionDigits.isEmpty()) {
            throw new MoneyParseException(Reason.INVALID);
        }
        String fraction = fractionDigits == null ? "" : fractionDigits;
        // BigDecimal keeps the written scale ("1.50" has scale 2), so the check is exact: JPY
        // rejects "1.0" just as EUR rejects "1.005".
        BigDecimal value = new BigDecimal(
                (integerDigits.isEmpty() ? "0" : integerDigits) + (fraction.isEmpty() ? "" : "." + fraction));
        if (value.scale() > currency.fractionDigits()) {
            throw new MoneyParseException(Reason.TOO_MANY_DECIMALS);
        }
        BigDecimal minor = value.movePointRight(currency.fractionDigits());
        if (minor.signum() == 0) {
            throw new MoneyParseException(Reason.ZERO);
        }
        if (minor.compareTo(MAX) > 0) {
            throw new MoneyParseException(Reason.TOO_LARGE);
        }
        return AmountMinor.of(minor.longValueExact());
    }

    /** ASCII 0-9 only; unlike Character.isDigit, which also accepts e.g. Arabic-Indic digits. */
    private static boolean isAsciiDigits(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }
}
