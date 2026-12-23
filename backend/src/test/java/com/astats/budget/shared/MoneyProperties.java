package com.astats.budget.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigInteger;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Label;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.LongRange;

/**
 * Property-based tests (jqwik) over currencies with 0, 2 and 3 decimals: every valid amount survives
 * format → parse, and every valid way of writing an amount parses to its canonical form.
 */
class MoneyProperties {

    @Property
    @Label("parse(format(n)) == n for every valid n")
    void formatThenParseIsIdentity(
            @ForAll @LongRange(min = AmountMinor.MIN, max = AmountMinor.MAX) long minor,
            @ForAll("currencies") CurrencyCode currency) {
        AmountMinor amount = AmountMinor.of(minor);

        String formatted = MoneyFormatter.format(amount, currency);

        assertThat(MoneyParser.parse(formatted, currency, DecimalStyle.DOT)).isEqualTo(amount);
        String commaStyle = formatted.replace('.', ',');
        assertThat(MoneyParser.parse(commaStyle, currency, DecimalStyle.COMMA)).isEqualTo(amount);
    }

    @Property
    @Label("format(parse(x)) == canonical(x) for every valid way of writing an amount")
    void parseThenFormatIsCanonical(@ForAll("writtenAmounts") WrittenAmount x) {
        AmountMinor parsed = MoneyParser.parse(x.text(), x.currency(), x.style());

        assertThat(MoneyFormatter.format(parsed, x.currency())).isEqualTo(x.canonical());
    }

    @Provide
    Arbitrary<CurrencyCode> currencies() {
        return Arbitraries.of("JPY", "EUR", "KWD").map(CurrencyCode::of);
    }

    /**
     * Amounts written with optional leading zeros, optional (and possibly fewer than all) decimals,
     * an optional empty integer part (".5"), in either style. The canonical form is computed
     * independently of the parser: integer arithmetic on the digit strings.
     */
    @Provide
    Arbitrary<WrittenAmount> writtenAmounts() {
        return currencies().flatMap(currency -> {
            int digits = currency.fractionDigits();
            return Arbitraries.integers().between(0, digits).flatMap(written -> {
                // Writing fewer decimals than the currency has only works if the dropped ones
                // are zeros: "12.5" EUR is 1250, so generate multiples of 10^(dropped digits).
                long unit = BigInteger.TEN.pow(digits - written).longValueExact();
                Arbitrary<Long> minor =
                        Arbitraries.longs().between(1, AmountMinor.MAX / unit).map(k -> k * unit);
                Arbitrary<Integer> leadingZeros = Arbitraries.integers().between(0, 3);
                Arbitrary<Boolean> omitZeroInteger = Arbitraries.of(true, false);
                Arbitrary<DecimalStyle> style = Arbitraries.of(DecimalStyle.class);
                return Combinators.combine(minor, leadingZeros, omitZeroInteger, style)
                        .as((m, zeros, omit, s) -> write(m, currency, written, zeros, omit, s));
            });
        });
    }

    private static WrittenAmount write(
            long minor,
            CurrencyCode currency,
            int decimalsWritten,
            int leadingZeros,
            boolean omitZeroInteger,
            DecimalStyle style) {
        int digits = currency.fractionDigits();
        long scale = BigInteger.TEN.pow(digits).longValueExact();
        long integerPart = minor / scale;
        String fraction = digits == 0 ? "" : String.format("%0" + digits + "d", minor % scale);
        String canonical = digits == 0 ? Long.toString(integerPart) : integerPart + "." + fraction;

        // ".5" is a valid way to write 0.50, but only when some decimals are written.
        boolean omitInteger = omitZeroInteger && integerPart == 0 && decimalsWritten > 0;
        String integerText = omitInteger ? "" : "0".repeat(leadingZeros) + integerPart;
        String text = decimalsWritten == 0
                ? integerText
                : integerText + style.separator() + fraction.substring(0, decimalsWritten);
        return new WrittenAmount(text, currency, style, canonical);
    }

    record WrittenAmount(String text, CurrencyCode currency, DecimalStyle style, String canonical) {}
}
