package io.github.technoflask.flowpay.wallet.limit.usecase;

import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.ledger.protocol.ReadLedger;
import io.github.technoflask.flowpay.wallet.limit.domain.BalanceCapReservations;
import io.github.technoflask.flowpay.wallet.limit.domain.BalanceCapUse;
import io.github.technoflask.flowpay.wallet.limit.domain.FundingWindowTotals;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTier;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTierName;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitUse;
import io.github.technoflask.flowpay.wallet.limit.domain.WalletLimits;
import io.github.technoflask.flowpay.wallet.limit.domain.WindowTotals;
import io.github.technoflask.flowpay.wallet.limit.protocol.FindLimitTier;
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
 * and Inflow come from {@link WindowTotals}, the same queries the Transfer checks run under their
 * locks; the Funding Limit's use and the Balance Cap's reservations come from Funding's answers
 * ({@link FundingWindowTotals}, {@link BalanceCapReservations}), the same sums Open Funding and the
 * Transfer checks decide on. What the Wallet holds comes from {@link ReadLedger#held}, a SQL sum
 * over the same accounts the checks sum in memory once they are locked.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ReadWalletLimits {

    private final FindLimitTier limitTiers;
    private final WindowTotals windowTotals;
    private final FundingWindowTotals fundingTotals;
    private final BalanceCapReservations reservations;
    private final ReadLedger ledger;
    private final Clock clock;

    /** The Limits of the Wallet's tier and what it has used of each, as of now. */
    @Transactional(readOnly = true)
    public WalletLimits of(UUID walletId, LimitTierName tierName) {
        LimitTier tier = limitTiers.named(tierName);
        Instant now = Timestamps.now(clock);
        return new WalletLimits(
                tier.limitWindow(),
                tier.transferMaximum(),
                new LimitUse(tier.outflowLimit(), windowTotals.outflow(walletId, tier, now)),
                new LimitUse(tier.inflowLimit(), windowTotals.inflow(walletId, tier, now)),
                tier.fundingMaximum(),
                new LimitUse(tier.fundingLimit(), fundingTotals.funded(walletId, tier, now)),
                new BalanceCapUse(
                        tier.balanceCap(),
                        ledger.held(walletId, tier.currency()),
                        reservations.reservedFor(walletId, tier.currency())));
    }
}
