package io.github.technoflask.flowpay.wallet.wallet.usecase;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.contracts.kyc.KycVerified;
import io.github.technoflask.flowpay.wallet.wallet.domain.LimitTierName;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LimitTierPolicyTest {

    /** S-11.9: KycVerified carries no tier yet. */
    @Test
    void everyVerifiedCustomerIsRegularInM2() {
        assertThat(new LimitTierPolicy().tierFor(new KycVerified(UUID.randomUUID(), Instant.now())))
                .isEqualTo(LimitTierName.REGULAR);
    }
}
