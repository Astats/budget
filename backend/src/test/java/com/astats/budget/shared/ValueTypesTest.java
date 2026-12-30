package com.astats.budget.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigInteger;
import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ValueTypesTest {

    @Nested
    class AmountMinorBounds {

        @Test
        @DisplayName("accepts 1 and 10^13")
        void acceptsBounds() {
            assertThat(AmountMinor.of(1).value()).isEqualTo(1);
            assertThat(AmountMinor.of(10_000_000_000_000L).value()).isEqualTo(AmountMinor.MAX);
        }

        @ParameterizedTest
        @ValueSource(longs = {0, -1, 10_000_000_000_001L, Long.MIN_VALUE, Long.MAX_VALUE})
        @DisplayName("rejects values outside 1..10^13")
        void rejectsOutOfRange(long value) {
            assertThatIllegalArgumentException().isThrownBy(() -> AmountMinor.of(value));
        }
    }

    @Nested
    class CurrencyCodes {

        @Test
        @DisplayName("knows the minor units of JPY, EUR and KWD")
        void fractionDigits() {
            assertThat(CurrencyCode.of("JPY").fractionDigits()).isZero();
            assertThat(CurrencyCode.of("EUR").fractionDigits()).isEqualTo(2);
            assertThat(CurrencyCode.of("KWD").fractionDigits()).isEqualTo(3);
            assertThat(CurrencyCode.of("EUR")).hasToString("EUR");
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "eur", "EURO", "EU", "E1R", "ABC", "XXX", "XAU"})
        @DisplayName("rejects malformed, unknown and unit-less codes")
        void rejectsInvalid(String code) {
            assertThatIllegalArgumentException().isThrownBy(() -> CurrencyCode.of(code));
            assertThat(CurrencyCode.isValid(code)).isFalse();
        }

        @Test
        @DisplayName("isValid accepts a real currency")
        void isValid() {
            assertThat(CurrencyCode.isValid("USD")).isTrue();
        }
    }

    @Nested
    class MoneyTotals {

        @Test
        @DisplayName("1,000 x 10^13 exceeds 2^53 and stays exact as a string")
        void largeSumsAreExactStrings() {
            long sum = 1_000 * AmountMinor.MAX + 1;

            assertThat(sum).isGreaterThan(1L << 53);
            assertThat(new MoneyTotal(BigInteger.valueOf(sum)).toContractString())
                    .isEqualTo("10000000000000001");
            // A JavaScript number (a double) could not have held this exactly:
            assertThat((long) (double) sum).isNotEqualTo(sum);
        }

        @Test
        @DisplayName("income minus expenses can be negative")
        void negativeTotals() {
            MoneyTotal total = new MoneyTotal(BigInteger.valueOf(100)).minus(new MoneyTotal(BigInteger.valueOf(250)));
            assertThat(total.toContractString()).isEqualTo("-150");
            assertThat(total.minus(total)).isEqualTo(MoneyTotal.ZERO);
        }

        @Test
        @DisplayName("1,000,000 x 10^13, the most a user can have, is more than a long can hold")
        void largerThanLong() {
            BigInteger sum = BigInteger.valueOf(AmountMinor.MAX).multiply(BigInteger.valueOf(1_000_000));

            assertThat(sum).isGreaterThan(BigInteger.valueOf(Long.MAX_VALUE));
            assertThat(MoneyTotal.ZERO.minus(new MoneyTotal(sum)).toContractString())
                    .isEqualTo("-10000000000000000000");
        }
    }

    @Nested
    class Kinds {

        @Test
        @DisplayName("maps to and from the contract values")
        void apiValues() {
            assertThat(Kind.INCOME.apiValue()).isEqualTo("income");
            assertThat(Kind.fromApiValue("expense")).isEqualTo(Kind.EXPENSE);
        }

        @ParameterizedTest
        @ValueSource(strings = {"INCOME", "Income", "transfer", ""})
        @DisplayName("rejects anything else, case-sensitively")
        void rejectsUnknown(String value) {
            assertThatIllegalArgumentException().isThrownBy(() -> Kind.fromApiValue(value));
        }
    }

    @Nested
    class DateRanges {

        private final LocalDate start = LocalDate.of(2016, 1, 1);

        @Test
        @DisplayName("is inclusive on both ends")
        void inclusive() {
            DateRange range = DateRange.of(start, LocalDate.of(2016, 1, 31));
            assertThat(range.contains(start)).isTrue();
            assertThat(range.contains(LocalDate.of(2016, 1, 31))).isTrue();
            assertThat(range.contains(LocalDate.of(2015, 12, 31))).isFalse();
            assertThat(range.contains(LocalDate.of(2016, 2, 1))).isFalse();
        }

        @Test
        @DisplayName("allows a single day and exactly ten years")
        void bounds() {
            assertThat(DateRange.of(start, start).from()).isEqualTo(start);
            assertThat(DateRange.of(start, LocalDate.of(2025, 12, 31)).to()).isEqualTo(LocalDate.of(2025, 12, 31));
        }

        @Test
        @DisplayName("rejects a reversed range")
        void reversed() {
            assertThatThrownBy(() -> DateRange.of(start, start.minusDays(1)))
                    .isInstanceOfSatisfying(
                            UnprocessableEntityException.class,
                            e -> assertThat(e.code()).isEqualTo("date-range-reversed"));
        }

        @ParameterizedTest
        @ValueSource(strings = {"0000-12-31", "+10000-01-01", "-999999999-01-01", "+999999999-12-31"})
        @DisplayName("rejects years outside 1 to 9999")
        void yearOutOfRange(String text) {
            LocalDate date = LocalDate.parse(text);
            assertThatThrownBy(() -> DateRange.of(date, date))
                    .isInstanceOfSatisfying(
                            UnprocessableEntityException.class,
                            e -> assertThat(e.code()).isEqualTo("date-out-of-range"));
        }

        @Test
        @DisplayName("rejects ten years and a day")
        void tooLong() {
            assertThatThrownBy(() -> DateRange.of(start, LocalDate.of(2026, 1, 1)))
                    .isInstanceOfSatisfying(
                            UnprocessableEntityException.class,
                            e -> assertThat(e.code()).isEqualTo("date-range-too-long"));
        }
    }

    @Nested
    class DomainExceptions {

        @Test
        @DisplayName("have default codes")
        void defaultCodes() {
            assertThat(new NotFoundException().code()).isEqualTo("not-found");
            assertThat(new PreconditionFailedException().code()).isEqualTo("precondition-failed");
            assertThat(new PreconditionRequiredException().code()).isEqualTo("precondition-required");
            assertThat(new NotFoundException("category-not-found").code()).isEqualTo("category-not-found");
            assertThat(new PreconditionFailedException("x").code()).isEqualTo("x");
            assertThat(new PreconditionRequiredException("y").code()).isEqualTo("y");
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "Not-Found", "not_found", "-x", "x-", "a--b", "a b"})
        @DisplayName("reject codes that are not kebab-case")
        void rejectBadCodes(String code) {
            assertThatIllegalArgumentException().isThrownBy(() -> new ConflictException(code));
        }
    }
}
