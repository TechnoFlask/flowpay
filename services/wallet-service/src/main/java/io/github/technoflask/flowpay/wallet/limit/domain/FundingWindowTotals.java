package io.github.technoflask.flowpay.wallet.limit.domain;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import java.time.Instant;
import java.util.UUID;

/**
 * How much has been funded into a Wallet since an instant: the "used" of its Funding Limit. Limit
 * states what it needs; Funding answers (the same rule as {@link WindowTotals}, I-15.9), so Limit
 * never sees Funding's table or statuses.
 *
 * <p>Contract for implementations: count top-ups opened strictly after {@code since}, Pending ones
 * included, since each holds its reservation until it settles (S-18.1); count nothing that moved no
 * money and never will (Declined, Cancelled); return zero, not empty, when nothing counts.
 *
 * <p>For display only: Open Funding decides on the same sum itself, under its lock.
 */
public interface FundingWindowTotals {

    /** The Wallet's top-ups opened after {@code since}, in {@code currency}. */
    Money fundedSince(UUID walletId, Instant since, Currency currency);

    /**
     * What counts towards the Funding Limit: top-ups in {@code tier}'s window ending at {@code
     * now}.
     */
    default Money funded(UUID walletId, LimitTier tier, Instant now) {
        return fundedSince(walletId, tier.windowStart(now), tier.currency());
    }
}
