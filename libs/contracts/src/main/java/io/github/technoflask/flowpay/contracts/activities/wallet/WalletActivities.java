package io.github.technoflask.flowpay.contracts.activities.wallet;

import io.temporal.activity.ActivityInterface;
import io.temporal.activity.ActivityMethod;

/**
 * What a top-up asks of wallet-service, which alone moves money (ADR-0001). wallet-service's worker
 * implements it on {@link #TASK_QUEUE}; payment-service's top-up workflow calls it through an
 * activity stub on that queue.
 *
 * <p>Every activity runs at least once, so each is idempotent on the top-up id: a retry returns the
 * first run's result. A business outcome (declined) comes back as a result value. A broken
 * invariant throws a non-retryable failure typed from {@link WalletActivityFailures}; any other
 * failure is transient, and Temporal retries it. Versioning rules: see {@code
 * contracts.activities}.
 */
@ActivityInterface
public interface WalletActivities {

    /** The task queue wallet-service's worker polls for these activities. */
    String TASK_QUEUE = "wallet";

    /**
     * Checks the Wallet can take the amount (provisioned, OPEN, within its limits and Balance Cap)
     * and records a PENDING Funding for the top-up, in one transaction. The PENDING Funding
     * reserves the headroom, so the decision holds: {@link #fundWallet} re-checks only that the
     * Wallet is still OPEN. A declined Funding is stored too, so a retry gets the same answer.
     */
    @ActivityMethod(name = "OpenFunding")
    OpenFundingResult openFunding(OpenFundingRequest request);

    /**
     * Completes the top-up's PENDING Funding: the amount fixed when it was opened moves from
     * Funding Clearing to the Main Balance, or the Funding is declined.
     */
    @ActivityMethod(name = "FundWallet")
    FundWalletResult fundWallet(FundWalletRequest request);

    /**
     * Cancels the top-up's PENDING Funding, releasing its reservation; no money moves. Call it only
     * once Stripe has confirmed the PaymentIntent is cancelled. A Funding that already settled is
     * left as it is and its status returned.
     */
    @ActivityMethod(name = "CancelFunding")
    CancelFundingResult cancelFunding(CancelFundingRequest request);
}
