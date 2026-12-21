package com.astats.budget.shared;

/** A decimal string that is not a valid {@link AmountMinor}; {@link #reason()} says why. */
public final class MoneyParseException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Why parsing failed; the CSV import reports these per row. */
    public enum Reason {
        EMPTY,
        /** Not a plain decimal: letters, exponent, grouping, the other separator, NaN, too long. */
        INVALID,
        NEGATIVE,
        ZERO,
        TOO_MANY_DECIMALS,
        TOO_LARGE
    }

    private final Reason reason;

    MoneyParseException(Reason reason) {
        // The input is not part of the message: it may be user data that ends up in a log.
        super("invalid amount: " + reason);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
