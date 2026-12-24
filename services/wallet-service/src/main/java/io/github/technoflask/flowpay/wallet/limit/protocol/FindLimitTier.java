package io.github.technoflask.flowpay.wallet.limit.protocol;

import io.github.technoflask.flowpay.wallet.limit.domain.LimitTier;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTierName;
import io.github.technoflask.flowpay.wallet.limit.persistence.LimitTierRepository;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** A Limit Tier by name, for the features that check a Wallet's Limits or provision one. */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class FindLimitTier {

    private final LimitTierRepository tiers;

    /**
     * The tier by name, for a name that must exist: a Wallet's (guaranteed by {@code
     * fk_wallet_limit_tier}) or the one provisioning picks.
     *
     * @throws IllegalStateException if there is none: a bug, or a tier whose migration is missing
     */
    public LimitTier named(LimitTierName name) {
        return tiers.find(name)
                .orElseThrow(() -> new IllegalStateException("No Limit Tier " + name));
    }
}
