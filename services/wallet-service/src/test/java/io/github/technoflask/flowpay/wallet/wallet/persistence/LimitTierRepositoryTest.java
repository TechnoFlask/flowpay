package io.github.technoflask.flowpay.wallet.wallet.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.wallet.ledger.domain.Currency;
import io.github.technoflask.flowpay.wallet.wallet.domain.LimitTier;
import io.github.technoflask.flowpay.wallet.wallet.domain.LimitTierName;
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

    /** The REGULAR amounts of S-11.9, as V3 seeds them. */
    @Test
    void readsTheSeededRegularTier() {
        LimitTier regular = limitTiers.find(LimitTierName.REGULAR).orElseThrow();

        assertThat(regular.name()).isEqualTo(LimitTierName.REGULAR);
        assertThat(regular.currency()).isEqualTo(Currency.INR);
        assertThat(regular.transferMaximum()).isEqualByComparingTo("50000.00");
        assertThat(regular.outflowLimit()).isEqualByComparingTo("100000.00");
        assertThat(regular.inflowLimit()).isEqualByComparingTo("200000.00");
        assertThat(regular.balanceCap()).isEqualByComparingTo("200000.00");
    }

    @Test
    void anUnknownTierIsEmpty() {
        assertThat(limitTiers.find(new LimitTierName("NO_SUCH_TIER"))).isEmpty();
    }
}
