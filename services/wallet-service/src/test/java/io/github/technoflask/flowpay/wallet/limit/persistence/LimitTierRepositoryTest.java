package io.github.technoflask.flowpay.wallet.limit.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTier;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTierName;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** {@link LimitTierRepository} against the migrated database, as wallet_app. */
@SpringBootTest
class LimitTierRepositoryTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
    }

    @Autowired private LimitTierRepository limitTiers;

    /** The REGULAR amounts and window, as V3 seeds them. */
    @Test
    void readsTheSeededRegularTier() {
        LimitTier regular = limitTiers.find(LimitTierName.REGULAR).orElseThrow();

        assertThat(regular.name()).isEqualTo(LimitTierName.REGULAR);
        assertThat(regular.currency()).isEqualTo(Currency.INR);
        assertThat(regular.transferMaximum()).isEqualTo(inr("50000.00"));
        assertThat(regular.outflowLimit()).isEqualTo(inr("100000.00"));
        assertThat(regular.inflowLimit()).isEqualTo(inr("200000.00"));
        assertThat(regular.balanceCap()).isEqualTo(inr("200000.00"));
        assertThat(regular.limitWindow()).isEqualTo(Duration.ofHours(24));
    }

    private static Money inr(String amount) {
        return Money.parse(amount, Currency.INR);
    }

    @Test
    void anUnknownTierIsEmpty() {
        assertThat(limitTiers.find(new LimitTierName("NO_SUCH_TIER"))).isEmpty();
    }
}
