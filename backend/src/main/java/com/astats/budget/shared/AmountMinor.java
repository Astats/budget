package com.astats.budget.shared;

/**
 * A single positive amount in the currency's minor units (cents for EUR, yen for JPY), 1 to 10^13
 * (AD9). The sign of a transaction comes from its {@link Kind}, never from the amount.
 */
public record AmountMinor(long value) {

    public static final long MIN = 1;

    /** 10^13 minor units: fits a JavaScript number exactly, and 10^6 of them still fit a long. */
    public static final long MAX = 10_000_000_000_000L;

    public AmountMinor {
        if (value < MIN || value > MAX) {
            throw new IllegalArgumentException("amountMinor must be within [1, 10^13]: " + value);
        }
    }

    public static AmountMinor of(long value) {
        return new AmountMinor(value);
    }
}
