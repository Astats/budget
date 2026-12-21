package com.astats.budget.shared;

/**
 * A sum of amounts in one currency, in minor units, possibly negative (income minus expenses).
 * Overflow throws instead of wrapping. In JSON a total is a decimal string (contract type
 * {@code MoneyTotal}): sums can exceed 2^53, which a JavaScript number can't hold exactly.
 */
public record MoneyTotal(long minor) {

    public static final MoneyTotal ZERO = new MoneyTotal(0);

    /** Adds an amount; throws ArithmeticException on overflow (impossible within the limits). */
    public MoneyTotal plus(AmountMinor amount) {
        return new MoneyTotal(Math.addExact(minor, amount.value()));
    }

    /** Throws ArithmeticException on overflow, never wraps. */
    public MoneyTotal minus(AmountMinor amount) {
        return new MoneyTotal(Math.subtractExact(minor, amount.value()));
    }

    /** Throws ArithmeticException on overflow, never wraps. */
    public MoneyTotal plus(MoneyTotal other) {
        return new MoneyTotal(Math.addExact(minor, other.minor));
    }

    /** The contract representation: {@code "-123456"}. */
    public String toContractString() {
        return Long.toString(minor);
    }
}
