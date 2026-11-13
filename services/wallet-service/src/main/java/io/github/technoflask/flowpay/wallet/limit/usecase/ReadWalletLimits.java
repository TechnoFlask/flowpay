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
 * A Wallet's Limits and how much of each is used, for its owner. A Customer sees their own Limits
 * (a limit kept secret from the person it binds only confuses them, and can be probed anyway); what
 * stays hidden is why a Transfer to someone else failed.
 *
 * <p>Read without locks: a snapshot that may be a moment old, which is fine for display. Outflow
 * and Inflow come from {@link WindowTotalsRepository}, the same queries the Transfer checks run
 * under their locks. What the Wallet holds comes from {@link Ledger#held}, a SQL sum over the same
 * accounts the checks sum in memory once they are locked.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ReadWalletLimits {

    private final LimitTierRepository limitTiers;
    private final WindowTotalsRepository windowTotals;
    private final Ledger ledger;
    private final Clock clock;

    /** The Limits of the Wallet's tier and what it has used of each, as of now. */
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
