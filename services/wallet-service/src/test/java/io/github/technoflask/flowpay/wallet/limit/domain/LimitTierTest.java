package io.github.technoflask.flowpay.wallet.limit.domain;

import static io.github.technoflask.flowpay.wallet.TestMoney.inr;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.wallet.TestTiers;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Whether a movement goes over a Limit is {@code Money.exceeds}, tested with Money. */
class LimitTierTest {

    @Test
    void theWindowStartsOneWindowBeforeNow() {
        Instant now = Instant.parse("2026-11-13T10:00:00Z");
        assertThat(TestTiers.small().windowStart(now))
                .isEqualTo(Instant.parse("2026-11-12T10:00:00Z"));
    }

    /** Names the missing Limit, so a broken row says which column. */
    @Test
    void aMissingLimitIsNamed() {
        assertThatNullPointerException()
                .isThrownBy(
                        () ->
                                new LimitTier(
                                        LimitTierName.REGULAR,
                                        Currency.INR,
                                        inr("50"),
                                        inr("100"),
                                        null,
                                        inr("300"),
                                        inr("150"),
                                        inr("250"),
                                        Duration.ofHours(24)))
                .withMessage("inflowLimit");
    }
}
