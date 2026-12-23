package com.astats.budget.shared;

import java.math.BigDecimal;

/** Formats minor units as a canonical plain decimal: {@code "1234.50"} (EUR), {@code "1234"} (JPY). */
public final class MoneyFormatter {

    private MoneyFormatter() {}

    /** Always a {@code .} separator, exactly {@code currency.fractionDigits()} decimals, no grouping. */
    public static String format(AmountMinor amount, CurrencyCode currency) {
        return BigDecimal.valueOf(amount.value(), currency.fractionDigits()).toPlainString();
    }
}
