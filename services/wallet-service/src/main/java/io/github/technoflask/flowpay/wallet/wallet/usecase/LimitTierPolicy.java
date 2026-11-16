package io.github.technoflask.flowpay.wallet.wallet.usecase;

import io.github.technoflask.flowpay.contracts.kyc.KycVerified;
import io.github.technoflask.flowpay.wallet.wallet.domain.LimitTierName;
import org.springframework.stereotype.Component;

/**
 * Decides a new Wallet's Limit Tier from the {@code KycVerified} that provisions it.
 *
 * <p>Every Wallet is {@code REGULAR} in M2 (S-11.9): {@code KycVerified} carries nothing a tier
 * could depend on yet. When KYC starts producing tiers, the rule changes here and nowhere else.
 */
@Component
public class LimitTierPolicy {

    public LimitTierName tierFor(KycVerified verified) {
        return LimitTierName.REGULAR;
    }
}
