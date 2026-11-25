package io.github.technoflask.flowpay.wallet.limit.domain;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import java.time.Instant;
import java.util.UUID;

/**
 * How much a Wallet has sent and received since an instant: the "used" of its Outflow and Inflow
 * Limits. Limit states what it needs; the feature that owns the movements answers (Transfer;
 * Funding answers {@link FundingWindowTotals} for the Funding Limit), so Limit never sees their
 * tables or statuses, and which of them count stays with their owner.
 *
 * <p>The caller passes the start of the Limit Window ({@link LimitTier#windowStart}); the window is
 * Limit's notion, not the implementer's.
 *
 * <p>Contract for implementations:
 *
 * <ul>
 *   <li>Count only movements that moved money (a Declined Transfer moved none).
 *   <li>Count a movement while its decision instant is strictly after {@code since}, with <b>no
 *       upper bound</b>: under the Wallet's locks no other movement of it can commit, so every row
 *       there was decided first and must count, even if its instant is a little after the caller's
 *       {@code now} (another instance's clock, or one stepped back). An upper bound would drop it
 *       and let the Limit be passed.
 *   <li>Return zero, not empty, when nothing counts.
 * </ul>
 *
 * <p><b>Safe for a decision only after the Wallet's Ledger Accounts are locked.</b> Every movement
 * out of (or into) a Wallet locks its Main Balance, so once it is locked no other one can commit
 * until this transaction ends; under READ COMMITTED a sum taken after the lock includes every
 * movement that was ahead. Read without locks it is a snapshot, fine for display only.
 */
public interface WindowTotals {

    /** The Wallet's outgoing movements decided after {@code since}, in {@code currency}. */
    Money outflowSince(UUID walletId, Instant since, Currency currency);

    /** The Wallet's incoming movements decided after {@code since}, in {@code currency}. */
    Money inflowSince(UUID walletId, Instant since, Currency currency);

    /**
     * The Wallet's Outflow: its outgoing movements in {@code tier}'s window ending at {@code now}.
     */
    default Money outflow(UUID walletId, LimitTier tier, Instant now) {
        return outflowSince(walletId, tier.windowStart(now), tier.currency());
    }

    /**
     * The Wallet's Inflow: its incoming movements in {@code tier}'s window ending at {@code now}.
     */
    default Money inflow(UUID walletId, LimitTier tier, Instant now) {
        return inflowSince(walletId, tier.windowStart(now), tier.currency());
    }
}
