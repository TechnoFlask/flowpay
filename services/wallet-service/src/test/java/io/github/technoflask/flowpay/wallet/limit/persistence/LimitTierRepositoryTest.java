package io.github.technoflask.flowpay.wallet.limit.persistence;

import static io.github.technoflask.flowpay.wallet.TestMoney.inr;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTier;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTierName;
import io.github.technoflask.flowpay.wallet.limit.protocol.FindLimitTier;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** {@link LimitTierRepository} and {@link FindLimitTier} against the migrated database. */
@SpringBootTest
class LimitTierRepositoryTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
    }

    @Autowired private LimitTierRepository limitTiers;
    @Autowired private FindLimitTier findLimitTier;

    /** The REGULAR amounts and window, as V3 seeds them and V4 adds the Funding Limits. */
    @Test
    void readsTheSeededRegularTier() {
        LimitTier regular = limitTiers.find(LimitTierName.REGULAR).orElseThrow();

        assertThat(regular.name()).isEqualTo(LimitTierName.REGULAR);
        assertThat(regular.currency()).isEqualTo(Currency.INR);
        assertThat(regular.transferMaximum()).isEqualTo(inr("50000.00"));
        assertThat(regular.outflowLimit()).isEqualTo(inr("100000.00"));
        assertThat(regular.inflowLimit()).isEqualTo(inr("200000.00"));
        assertThat(regular.balanceCap()).isEqualTo(inr("200000.00"));
        assertThat(regular.fundingMaximum()).isEqualTo(inr("50000.00"));
        assertThat(regular.fundingLimit()).isEqualTo(inr("100000.00"));
        assertThat(regular.limitWindow()).isEqualTo(Duration.ofHours(24));
        assertThat(findLimitTier.named(LimitTierName.REGULAR)).isEqualTo(regular);
    }

    @Test
    void anUnknownTierIsEmptyToFindAndAnErrorByName() {
        LimitTierName unknown = new LimitTierName("NO_SUCH_TIER");

        assertThat(limitTiers.find(unknown)).isEmpty();
        assertThatIllegalStateException()
                .isThrownBy(() -> findLimitTier.named(unknown))
                .withMessageContaining("NO_SUCH_TIER");
    }
}
