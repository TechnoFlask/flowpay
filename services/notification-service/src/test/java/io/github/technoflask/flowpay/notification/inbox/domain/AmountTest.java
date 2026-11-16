package io.github.technoflask.flowpay.notification.inbox.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AmountTest {

    @ParameterizedTest
    @CsvSource({
        "0.50, ₹0.50",
        "500.00, ₹500.00",
        "1500.00, '₹1,500.00'",
        "15000, '₹15,000'",
        "150000.75, '₹1,50,000.75'",
        "1500000, '₹15,00,000'",
        "123456789012.34, '₹1,23,45,67,89,012.34'"
    })
    void showsRupeesWithIndianGrouping(String value, String shown) {
        assertThat(new Amount(new BigDecimal(value), "INR").display()).isEqualTo(shown);
    }

    @Test
    void showsAnotherCurrencyByItsCode() {
        assertThat(new Amount(new BigDecimal("1500.00"), "USD").display()).isEqualTo("1500.00 USD");
    }

    @Test
    void refusesANegativeAmountOrAnInvalidCurrency() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new Amount(new BigDecimal("-1"), "INR"));
        assertThatIllegalArgumentException().isThrownBy(() -> new Amount(BigDecimal.ONE, "inr"));
    }
}
