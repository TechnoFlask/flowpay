package io.github.technoflask.flowpay.wallet.limit.domain;

import static io.github.technoflask.flowpay.wallet.TestMoney.inr;
import static org.assertj.core.api.Assertions.assertThat;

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
}
