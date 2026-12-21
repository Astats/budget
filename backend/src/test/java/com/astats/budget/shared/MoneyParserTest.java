package com.astats.budget.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.astats.budget.shared.MoneyParseException.Reason;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MoneyParserTest {

    private static final CurrencyCode JPY = CurrencyCode.of("JPY");
    private static final CurrencyCode EUR = CurrencyCode.of("EUR");
    private static final CurrencyCode KWD = CurrencyCode.of("KWD");

    @DisplayName("parses valid amounts per currency exponent")
    @ParameterizedTest(name = "{0} {1} {2} -> {3}")
    @CsvSource(
            delimiter = '|',
            value = {
                "1               | JPY | DOT   | 1",
                "1234            | JPY | DOT   | 1234",
                "0001234         | JPY | DOT   | 1234",
                "12.34           | EUR | DOT   | 1234",
                "12,34           | EUR | COMMA | 1234",
                "12.3            | EUR | DOT   | 1230",
                "12              | EUR | DOT   | 1200",
                ".5              | EUR | DOT   | 50",
                ",05             | EUR | COMMA | 5",
                "0.01            | EUR | DOT   | 1",
                "1.234           | KWD | DOT   | 1234",
                "1,5             | KWD | COMMA | 1500",
                "0.001           | KWD | DOT   | 1",
                "100000000000.00 | EUR | DOT   | 10000000000000",
                "10000000000000  | JPY | DOT   | 10000000000000",
                "10000000000.000 | KWD | DOT   | 10000000000000",
            })
    void parsesValidAmounts(String input, String currency, DecimalStyle style, long expectedMinor) {
        assertThat(MoneyParser.parse(input, CurrencyCode.of(currency), style).value())
                .isEqualTo(expectedMinor);
    }

    @Test
    @DisplayName("ignores surrounding whitespace")
    void ignoresSurroundingWhitespace() {
        assertThat(MoneyParser.parse("  12.50\t", EUR, DecimalStyle.DOT).value())
                .isEqualTo(1250);
    }

    @DisplayName("rejects invalid amounts with a reason")
    @ParameterizedTest(name = "\"{0}\" {1} {2} -> {3}")
    @CsvSource(
            delimiter = '|',
            value = {
                "''               | EUR | DOT   | EMPTY",
                "'   '            | EUR | DOT   | EMPTY",
                "-1               | EUR | DOT   | NEGATIVE",
                "-0.01            | EUR | DOT   | NEGATIVE",
                "(5.00)           | EUR | DOT   | NEGATIVE",
                "0                | EUR | DOT   | ZERO",
                "0.00             | EUR | DOT   | ZERO",
                ".0               | EUR | DOT   | ZERO",
                "1.005            | EUR | DOT   | TOO_MANY_DECIMALS",
                "1.0              | JPY | DOT   | TOO_MANY_DECIMALS",
                "1.0000           | KWD | DOT   | TOO_MANY_DECIMALS",
                "100000000000.01  | EUR | DOT   | TOO_LARGE",
                "10000000000001   | JPY | DOT   | TOO_LARGE",
                "99999999999999999999999999999 | JPY | DOT | TOO_LARGE",
                "1e3              | EUR | DOT   | INVALID",
                "1E3              | EUR | DOT   | INVALID",
                "1.5e2            | EUR | DOT   | INVALID",
                "1,234.56         | EUR | DOT   | INVALID",
                "1.234,56         | EUR | COMMA | INVALID",
                "1 234            | EUR | DOT   | INVALID",
                "1'234            | EUR | DOT   | INVALID",
                "12,50            | EUR | DOT   | INVALID",
                "12.50            | EUR | COMMA | INVALID",
                "+5               | EUR | DOT   | INVALID",
                "NaN              | EUR | DOT   | INVALID",
                "Infinity         | EUR | DOT   | INVALID",
                "0x10             | EUR | DOT   | INVALID",
                "€5               | EUR | DOT   | INVALID",
                "5 EUR            | EUR | DOT   | INVALID",
                "١٢٣              | EUR | DOT   | INVALID",
                ".                | EUR | DOT   | INVALID",
                "5.               | EUR | DOT   | INVALID",
                "1.2.3            | EUR | DOT   | INVALID",
            })
    void rejectsInvalidAmounts(String input, String currency, DecimalStyle style, Reason reason) {
        assertThatThrownBy(() -> MoneyParser.parse(input, CurrencyCode.of(currency), style))
                .isInstanceOfSatisfying(
                        MoneyParseException.class, e -> assertThat(e.reason()).isEqualTo(reason));
    }

    @Test
    @DisplayName("rejects overlong input before parsing it")
    void rejectsOverlongInput() {
        String longZeros = "0".repeat(MoneyParser.MAX_LENGTH) + "1";
        assertThatThrownBy(() -> MoneyParser.parse(longZeros, JPY, DecimalStyle.DOT))
                .isInstanceOfSatisfying(
                        MoneyParseException.class, e -> assertThat(e.reason()).isEqualTo(Reason.INVALID));
    }

    @Test
    @DisplayName("does not put the input into the exception message")
    void messageDoesNotLeakInput() {
        assertThatThrownBy(() -> MoneyParser.parse("secret-1", EUR, DecimalStyle.DOT))
                .hasMessageNotContaining("secret");
    }

    @DisplayName("formats canonically: dot, all decimals, no grouping")
    @ParameterizedTest(name = "{0} {1} -> {2}")
    @CsvSource({
        "1,              JPY, 1",
        "1234567,        JPY, 1234567",
        "1,              EUR, 0.01",
        "1250,           EUR, 12.50",
        "10000000000000, EUR, 100000000000.00",
        "1,              KWD, 0.001",
        "1500,           KWD, 1.500",
    })
    void formats(long minor, String currency, String expected) {
        assertThat(MoneyFormatter.format(AmountMinor.of(minor), CurrencyCode.of(currency)))
                .isEqualTo(expected);
    }

    @Test
    @DisplayName("formats what it parses in both styles")
    void styleOnlyChangesTheSeparator() {
        assertThat(MoneyParser.parse("7,5", KWD, DecimalStyle.COMMA))
                .isEqualTo(MoneyParser.parse("7.5", KWD, DecimalStyle.DOT));
    }
}
