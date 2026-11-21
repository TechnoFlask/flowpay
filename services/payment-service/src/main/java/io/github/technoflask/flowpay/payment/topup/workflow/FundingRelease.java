package io.github.technoflask.flowpay.payment.topup.workflow;

import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivities;
import io.github.technoflask.flowpay.platform.Alerts;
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
 */
@RequiredArgsConstructor
final class FundingRelease {

    /** Not Lombok's @Slf4j: this logger stays quiet while the workflow replays. */
    private static final Logger log = Workflow.getLogger(FundingRelease.class);

    private final WalletActivities wallet;

    void release(UUID topUpId) {
        CancelFundingResult released = wallet.cancelFunding(new CancelFundingRequest(topUpId));
        if (released.outcome() == CancelFundingResult.Outcome.COMPLETED) {
            log.error(
                    Alerts.ALERT,
                    "Top-up {}: releasing its Funding found it COMPLETED; money is in a Wallet"
                            + " the saga is unwinding. Check the Wallet against Stripe",
                    topUpId);
        }
    }
}
