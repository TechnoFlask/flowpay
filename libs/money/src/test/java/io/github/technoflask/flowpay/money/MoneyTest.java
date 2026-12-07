package io.github.technoflask.flowpay.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** ADR-0004: exact decimals at the currency's scale, never rounded. */
class MoneyTest {

    @ParameterizedTest
    @CsvSource({"100, 100.00", "100.5, 100.50", "100.500, 100.50", "0, 0.00", "1E+3, 1000.00"})
    void holdsTheCurrencysScale(String amount, String expected) {
        Money money = Money.parse(amount, Currency.INR);

        assertThat(money.amount().scale()).isEqualTo(2);
        assertThat(money.toPlainString()).isEqualTo(expected);
    }

    @Test
    void equalAmountsAreEqualWhateverTheyWereWrittenAs() {
        assertThat(Money.parse("100.5", Currency.INR))
                .isEqualTo(Money.parse("100.50", Currency.INR))
                .hasSameHashCodeAs(Money.parse("100.500", Currency.INR));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.001", "-0.005", "1.234"})
    void refusesMoreDecimalsThanTheCurrencyHasInsteadOfRounding(String amount) {
        assertThatIllegalArgumentException().isThrownBy(() -> Money.parse(amount, Currency.INR));
    }

    @Test
    void refusesWhatIsNotADecimal() {
        assertThatThrownBy(() -> Money.parse("ten", Currency.INR))
                .isInstanceOf(NumberFormatException.class);
        assertThatNullPointerException().isThrownBy(() -> new Money(null, Currency.INR));
        assertThatNullPointerException().isThrownBy(() -> new Money(BigDecimal.ONE, null));
    }

    @Test
    void addsSubtractsAndNegatesExactly() {
        Money a = Money.parse("0.10", Currency.INR);
        Money b = Money.parse("0.20", Currency.INR);

        assertThat(a.plus(b)).isEqualTo(Money.parse("0.30", Currency.INR));
        assertThat(a.minus(b)).isEqualTo(Money.parse("-0.10", Currency.INR));
        assertThat(a.negate()).isEqualTo(Money.parse("-0.10", Currency.INR));
        assertThat(a.negate().negate()).isEqualTo(a);
    }

    @Test
    void knowsItsSign() {
        assertThat(Money.parse("0.01", Currency.INR).isPositive()).isTrue();
        assertThat(Money.parse("-0.01", Currency.INR).isNegative()).isTrue();
        assertThat(Money.zero(Currency.INR).isZero()).isTrue();
        assertThat(Money.zero(Currency.INR).isPositive()).isFalse();
        assertThat(Money.zero(Currency.INR).isNegative()).isFalse();
    }

    @Test
    void ordersAmountsOfOneCurrency() {
        assertThat(Money.parse("9.99", Currency.INR))
                .isLessThan(Money.parse("10", Currency.INR))
                .isEqualByComparingTo(Money.parse("9.990", Currency.INR));
    }

    @Test
    void exceedsALimitOnlyWhenOverIt() {
        Money limit = Money.parse("100", Currency.INR);
        assertThat(Money.parse("100.01", Currency.INR).exceeds(limit)).isTrue();
        assertThat(Money.parse("100", Currency.INR).exceeds(limit)).isFalse();
        assertThat(Money.parse("99.99", Currency.INR).exceeds(limit)).isFalse();
    }

    @Test
    void showsAsPlainDigitsWithTheCurrency() {
        assertThat(Money.parse("1500", Currency.INR)).hasToString("1500.00 INR");
    }
}
