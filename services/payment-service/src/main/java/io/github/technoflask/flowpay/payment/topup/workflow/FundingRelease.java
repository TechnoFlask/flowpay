package io.github.technoflask.flowpay.payment.topup.workflow;

import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivities;
import io.github.technoflask.flowpay.platform.Alerts;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.ApplicationFailure;
import io.temporal.workflow.Workflow;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;

/**
 * The saga's compensation for Open Funding: Cancel Funding releases the reservation of Funding
 * Limit and Balance Cap headroom (S-18.9).
 *
 * <p>Idempotent, like every compensation must be, and done once the reservation is no longer held:
 *
 * <ul>
 *   <li>CANCELLED: released now (or by an earlier try);
 *   <li>DECLINED: already released, by a FundWallet that declined. That is the pivot step failing
 *       inside wallet-service's own transaction, which ends the reservation itself (S-21.13);
 *   <li>COMPLETED: money in a Wallet. The saga compensates only before Funding or after a declined
 *       one, so this is a broken invariant: a human is told, and nothing is done for them.
 * </ul>
 *
 * <p>Cancel Funding failing outright (a non-retryable failure from wallet-service) is not one of
 * them, and holding a reservation nobody can release is no state to close on (S-21.14). So it is
 * rethrown as a plain {@link StuckException}: that fails the workflow <em>task</em>, not the
 * workflow. The workflow stays open with everything it did, Temporal retries the task, and each
 * attempt alerts. The failure is in the history, so only a deploy of workflow code that handles it,
 * or a Temporal reset to before the release, moves it on.
 */
@RequiredArgsConstructor
final class FundingRelease {

    /** Not Lombok's @Slf4j: this logger stays quiet while the workflow replays. */
    private static final Logger log = Workflow.getLogger(FundingRelease.class);

    private final WalletActivities wallet;

    void release(UUID topUpId) {
        CancelFundingResult released;
        try {
            released = wallet.cancelFunding(new CancelFundingRequest(topUpId));
        } catch (ActivityFailure e) {
            log.error(
                    Alerts.ALERT,
                    "Top-up {}: releasing its Funding broke ({}); the workflow is held open,"
                            + " retrying its task. Fix the cause, then deploy a fix or reset the"
                            + " workflow to before CancelFunding",
                    topUpId,
                    e.getCause() instanceof ApplicationFailure cause
                            ? cause.getType() + ": " + cause.getOriginalMessage()
                            : String.valueOf(e.getCause()));
            throw new StuckException(topUpId, e);
        }
        if (released.outcome() == CancelFundingResult.Outcome.COMPLETED) {
            log.error(
                    Alerts.ALERT,
                    "Top-up {}: releasing its Funding found it COMPLETED; money is in a Wallet"
                            + " the saga is unwinding. Check the Wallet against Stripe",
                    topUpId);
        }
    }

    /**
     * Not a {@link io.temporal.failure.TemporalFailure} on purpose: Temporal fails the workflow
     * task on it and retries, rather than failing the workflow.
     */
    static final class StuckException extends RuntimeException {

        StuckException(UUID topUpId, ActivityFailure cause) {
            super("Top-up " + topUpId + ": Cancel Funding failed; the workflow is held", cause);
        }
    }
}
