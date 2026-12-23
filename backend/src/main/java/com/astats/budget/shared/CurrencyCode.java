package com.astats.budget.shared;

import java.util.Currency;
import java.util.regex.Pattern;

/**
 * An ISO 4217 currency code that {@link java.util.Currency} knows and that has minor units, so
 * pseudo-currencies such as gold ({@code XAU}) or "no currency" ({@code XXX}) are rejected.
 */
public record CurrencyCode(String code) {

    private static final Pattern FORMAT = Pattern.compile("[A-Z]{3}");

    public CurrencyCode {
        if (!FORMAT.matcher(code).matches()) {
            throw new IllegalArgumentException("currency must be three upper-case letters");
        }
        Currency currency;
        try {
            currency = Currency.getInstance(code);
        } catch (IllegalArgumentException unknown) {
            throw new IllegalArgumentException("unknown ISO 4217 currency: " + code, unknown);
        }
        if (currency.getDefaultFractionDigits() < 0) {
            throw new IllegalArgumentException("currency has no minor units: " + code);
        }
    }

    public static CurrencyCode of(String code) {
        return new CurrencyCode(code);
    }

    /** True if {@code code} would be accepted by {@link #of}, for validation without exceptions. */
    public static boolean isValid(String code) {
        try {
            of(code);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Number of minor-unit digits: 0 for JPY, 2 for EUR, 3 for KWD. */
    public int fractionDigits() {
        return Currency.getInstance(code).getDefaultFractionDigits();
    }

    @Override
    public String toString() {
        return code;
    }
}
