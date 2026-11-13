package io.github.technoflask.flowpay.wallet.limit.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class LimitTierTest {

    @Test
    void reachingALimitExactlyDoesNotExceedIt() {
        assertThat(LimitTier.wouldExceed(inr("60"), inr("40"), inr("100"))).isFalse();
    }

    @Test
    void aPaisaOverExceedsIt() {
        assertThat(LimitTier.wouldExceed(inr("60"), inr("40.01"), inr("100"))).isTrue();
    }

    /** By value: 100 and 100.00 are the same Limit, though {@code BigDecimal.equals} disagrees. */
    @Test
    void comparesByValueNotScale() {
        Money limit = new Money(new BigDecimal("100"), Currency.INR);
        assertThat(LimitTier.wouldExceed(inr("0"), inr("100.00"), limit)).isFalse();
    }

    @Test
    void theWindowStartsOneWindowBeforeNow() {
        Instant now = Instant.parse("2026-11-13T10:00:00Z");
        assertThat(tier(Duration.ofHours(24)).windowStart(now))
                .isEqualTo(Instant.parse("2026-11-12T10:00:00Z"));
    }

    private static LimitTier tier(Duration window) {
        return new LimitTier(
                LimitTierName.REGULAR,
                Currency.INR,
                inr("50"),
                inr("100"),
                inr("200"),
                inr("300"),
                window);
    }

    private static Money inr(String amount) {
        return Money.parse(amount, Currency.INR);
    }
}
