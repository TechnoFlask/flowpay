package io.github.technoflask.flowpay.contracts.activities.wallet;

import io.temporal.activity.ActivityInterface;
import io.temporal.activity.ActivityMethod;

/**
 * What a dispute asks of wallet-service: hold the disputed top-up's money, then release or forfeit
 * it once the dispute is decided. wallet-service's worker implements it on {@link
 * WalletActivities#TASK_QUEUE}; payment-service's Dispute workflow calls it through an activity
 * stub on that queue. Its own interface, not more methods on {@link WalletActivities}, so the
 * top-up's callers and fakes don't change.
 *
 * <p>Every activity is idempotent on the dispute id: a retry returns the first run's result. A
 * broken invariant throws a non-retryable failure typed from {@link WalletActivityFailures}; any
 * other failure is transient, and Temporal retries it. Versioning rules: see {@code
 * contracts.activities}.
 */
@ActivityInterface
public interface DisputeHoldActivities {

    /**
     * Moves {@code min(disputed amount, Main Balance)} from the top-up's Wallet's Main Balance to
     * its Disputed account, measured once: a retry returns the first hold, even if the Main Balance
     * has changed since. Call it only for a FUNDED Top-up. The hold may be zero, when the Customer
     * had already spent the money; the difference is the shortfall, the caller's to record.
     */
    @ActivityMethod(name = "HoldForDispute")
    DisputeHoldResult holdForDispute(HoldForDisputeRequest request);

    /** The dispute was won: the held money goes back to the Main Balance. */
    @ActivityMethod(name = "ReleaseDisputeHold")
    DisputeHoldResult releaseDisputeHold(DisputeHoldRequest request);

    /** The dispute was lost: the held money goes to Funding Clearing. */
    @ActivityMethod(name = "ForfeitDisputeHold")
    DisputeHoldResult forfeitDisputeHold(DisputeHoldRequest request);
}
