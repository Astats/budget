package com.astats.budget.shared;

import java.math.BigInteger;

/**
 * A sum of amounts in one currency, in minor units, possibly negative (income minus expenses). Not a
 * {@code long}: a user may have 1,000,000 transactions of up to 10^13, which is more than fits. In JSON
 * a total is a decimal string (contract type {@code MoneyTotal}), because a JavaScript number is exact
 * only up to 2^53.
 */
public record MoneyTotal(BigInteger minor) {

    public static final MoneyTotal ZERO = new MoneyTotal(BigInteger.ZERO);

    public MoneyTotal minus(MoneyTotal other) {
        return new MoneyTotal(minor.subtract(other.minor));
    }

    /** The contract representation: {@code "-123456"}. */
    public String toContractString() {
        return minor.toString();
    }
}
