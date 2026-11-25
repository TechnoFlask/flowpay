package io.github.technoflask.flowpay.contracts.activities.wallet;

import io.temporal.activity.ActivityInterface;
import io.temporal.activity.ActivityMethod;

/**
 * What a top-up asks of wallet-service, which alone moves money (ADR-0001). wallet-service's worker
 * implements it on {@link #TASK_QUEUE}; payment-service's top-up workflow calls it through an
 * activity stub on that queue.
 *
 * <p>Both activities run at least once, so both are idempotent on the top-up id: a retry returns
 * the first run's result. A business outcome (declined) comes back as a result value; only an
 * infrastructure failure throws, and Temporal retries it. Versioning rules: see {@code
 * contracts.activities}.
 */
@ActivityInterface
public interface WalletActivities {

    /** The task queue wallet-service's worker polls for these activities. */
    String TASK_QUEUE = "wallet";

    /**
     * Checks the Wallet can take the amount (provisioned, OPEN, within its limits and Balance Cap)
     * and records a PENDING Funding for the top-up, in one transaction. Advisory: {@link
     * #fundWallet} checks again under the ledger locks.
     */
    @ActivityMethod(name = "OpenFunding")
    OpenFundingResult openFunding(OpenFundingRequest request);

    /**
     * Completes the top-up's PENDING Funding: the amount fixed when it was opened moves from
     * Funding Clearing to the Main Balance, or the Funding is declined.
     */
    @ActivityMethod(name = "FundWallet")
    FundWalletResult fundWallet(FundWalletRequest request);
}
