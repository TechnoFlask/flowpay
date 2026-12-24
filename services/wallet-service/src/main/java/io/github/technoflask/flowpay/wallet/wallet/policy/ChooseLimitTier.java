package io.github.technoflask.flowpay.wallet.wallet.policy;

import io.github.technoflask.flowpay.contracts.events.kyc.KycVerified;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTierName;
import org.springframework.stereotype.Component;

/**
 * Decides a new Wallet's Limit Tier from the {@code KycVerified} that provisions it.
 *
 * <p>Every Wallet is {@code REGULAR} in M2: {@code KycVerified} carries nothing a tier could depend
 * on yet. When KYC starts producing tiers, the rule changes here and nowhere else.
 */
@Component
public class ChooseLimitTier {

    public LimitTierName forVerified(KycVerified verified) {
        return LimitTierName.REGULAR;
    }
}
