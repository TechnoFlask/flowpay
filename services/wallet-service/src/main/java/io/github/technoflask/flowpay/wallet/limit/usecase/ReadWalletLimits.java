package io.github.technoflask.flowpay.wallet.limit.usecase;

import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.ledger.usecase.Ledger;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTier;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTierName;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitUse;
import io.github.technoflask.flowpay.wallet.limit.domain.WalletLimits;
import io.github.technoflask.flowpay.wallet.limit.persistence.LimitTierRepository;
import io.github.technoflask.flowpay.wallet.limit.persistence.WindowTotalsRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A Wallet's Limits and how much of each is used, for its owner. Customers see their own Limits, as
 * wallets must publish their caps; what stays hidden is why a Transfer to someone else failed.
 *
 * <p>Read without locks: a snapshot that may be a moment old, which is fine for display. The used
 * figures come from the same queries the Transfer checks run under their locks.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ReadWalletLimits {

    private final LimitTierRepository limitTiers;
    private final WindowTotalsRepository windowTotals;
    private final Ledger ledger;
    private final Clock clock;

    @Transactional(readOnly = true)
    public WalletLimits of(UUID walletId, LimitTierName tierName) {
        LimitTier tier = limitTiers.get(tierName);
        Instant now = Timestamps.now(clock);
        return new WalletLimits(
                tier.limitWindow(),
                tier.transferMaximum(),
                new LimitUse(tier.outflowLimit(), windowTotals.outflow(walletId, tier, now)),
                new LimitUse(tier.inflowLimit(), windowTotals.inflow(walletId, tier, now)),
                new LimitUse(tier.balanceCap(), ledger.held(walletId, tier.currency())));
    }
}
