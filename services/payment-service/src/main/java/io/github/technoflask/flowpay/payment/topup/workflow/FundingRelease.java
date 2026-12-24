package io.github.technoflask.flowpay.payment.topup.workflow;

import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivities;
import io.github.technoflask.flowpay.payment.shared.workflow.ActivityFailures;
import io.github.technoflask.flowpay.platform.Alerts;
import io.temporal.failure.ActivityFailure;
import io.temporal.workflow.Workflow;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;

/**
 * The saga's compensation for Open Funding: Cancel Funding releases the reservation of Funding
 * Limit and Balance Cap headroom.
 *
 * <p>Idempotent, like every compensation must be, and done once the reservation is no longer held:
 *
 * <ul>
 *   <li>CANCELLED: released now (or by an earlier try);
 *   <li>DECLINED: already released, by a FundWallet that declined. That is the pivot step failing
 *       inside wallet-service's own transaction, which ends the reservation itself;
 *   <li>COMPLETED: money in a Wallet. The saga compensates only before Funding, or after one that
 *       declined or broke, so this is a broken invariant: a human is told, and nothing is done for
 *       them.
 * </ul>
 *
 * <p>Cancel Funding failing outright (a non-retryable failure from wallet-service, which an outage
 * never is) is none of them, and a reservation nobody released is no state to close on. So the
 * workflow alerts and calls again until it is answered, on {@link BrokenCall}'s schedule.
 */
@RequiredArgsConstructor
final class FundingRelease {

    /** Not Lombok's @Slf4j: this logger stays quiet while the workflow replays. */
    private static final Logger log = Workflow.getLogger(FundingRelease.class);

    private final WalletActivities wallet;

    void release(UUID topUpId) {
        CancelFundingResult released = cancelUntilAnswered(topUpId);
        if (released.outcome() == CancelFundingResult.Outcome.COMPLETED) {
            log.error(
                    Alerts.ALERT,
                    "Top-up {}: releasing its Funding found it COMPLETED; money is in a Wallet"
                            + " the saga is unwinding. Check the Wallet against Stripe",
                    topUpId);
        }
    }

    /** Cancel Funding, called again after each outright failure until wallet-service answers. */
    private CancelFundingResult cancelUntilAnswered(UUID topUpId) {
        BrokenCall broken = new BrokenCall();
        while (true) {
            try {
                CancelFundingResult answer =
                        wallet.cancelFunding(new CancelFundingRequest(topUpId));
                if (broken.failures() > 0) {
                    log.info(
                            "Top-up {}: its Funding is released after {} failed calls",
                            topUpId,
                            broken.failures());
                }
                return answer;
            } catch (ActivityFailure e) {
                if (broken.failed()) {
                    log.error(
                            Alerts.ALERT,
                            "Top-up {}: releasing its Funding failed ({}){}; calling again, at most"
                                    + " hourly. Fix wallet-service's Cancel Funding: the next call"
                                    + " moves on by itself",
                            topUpId,
                            ActivityFailures.describe(e),
                            broken.failingFor());
                }
            }
            Workflow.sleep(broken.nextWait());
        }
    }
}
