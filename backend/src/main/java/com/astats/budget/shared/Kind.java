package com.astats.budget.shared;

import java.util.Locale;

/** Whether money came in or went out; categories and transactions each have one. */
public enum Kind {
    INCOME,
    EXPENSE;

    /** The contract and CSV value: {@code income} or {@code expense}. */
    public String apiValue() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** The kind for {@code income} or {@code expense}; anything else throws IllegalArgumentException. */
    public static Kind fromApiValue(String value) {
        for (Kind kind : values()) {
            if (kind.apiValue().equals(value)) {
                return kind;
            }
        }
        throw new IllegalArgumentException("unknown kind");
    }
}
