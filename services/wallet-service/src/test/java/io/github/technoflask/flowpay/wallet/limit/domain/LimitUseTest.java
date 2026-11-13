package io.github.technoflask.flowpay.wallet.limit.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import org.junit.jupiter.api.Test;

class LimitUseTest {

    @Test
    void remainingIsTheLimitLessWhatIsUsed() {
        assertThat(new LimitUse(inr("100"), inr("60")).remaining()).isEqualTo(inr("40"));
    }

    /** A migration lowered the tier below what was already used: nothing left, not a negative. */
    @Test
    void remainingNeverGoesBelowZero() {
        assertThat(new LimitUse(inr("100"), inr("150")).remaining()).isEqualTo(inr("0"));
    }

    private static Money inr(String amount) {
        return Money.parse(amount, Currency.INR);
    }
}
