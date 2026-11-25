package io.github.technoflask.flowpay.payment.topup.workflow;

import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivities;
import io.github.technoflask.flowpay.platform.Alerts;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.ApplicationFailure;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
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
 * <p>Cancel Funding failing outright (a non-retryable failure from wallet-service, which an outage
 * never is) is none of them, and a reservation nobody released is no state to close on (S-21.14).
 * So the workflow alerts and calls again, on {@link StatusPolling}'s schedule (a minute, doubling,
 * then hourly), alerting again every {@link #REMINDER} while it keeps failing, with no limit. Each
 * call is a new activity, so once wallet-service is fixed the next one succeeds and the workflow
 * moves on by itself: no deploy, no reset.
 */
@RequiredArgsConstructor
final class FundingRelease {

    /** Not Lombok's @Slf4j: this logger stays quiet while the workflow replays. */
    private static final Logger log = Workflow.getLogger(FundingRelease.class);

    /** How often a release that keeps failing alerts again; the same as a held refund's. */
    static final Duration REMINDER = RefundAttention.REMINDER;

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
        StatusPolling backoff = new StatusPolling();
        long failingSince = 0;
        long lastAlert = 0;
        while (true) {
            ActivityFailure failure;
            try {
                CancelFundingResult answer =
                        wallet.cancelFunding(new CancelFundingRequest(topUpId));
                if (backoff.checks() > 0) {
                    log.info(
                            "Top-up {}: its Funding is released after {} failed calls",
                            topUpId,
                            backoff.checks());
                }
                return answer;
            } catch (ActivityFailure e) {
                failure = e;
            }
            long now = Workflow.currentTimeMillis();
            if (backoff.checks() == 0) {
                failingSince = now;
                lastAlert = now;
                alert(topUpId, failure, null);
            } else if (now - lastAlert >= REMINDER.toMillis()) {
                lastAlert = now;
                alert(topUpId, failure, Duration.ofMillis(now - failingSince));
            }
            Workflow.sleep(backoff.nextWait());
            backoff.checked();
        }
    }

    private static void alert(UUID topUpId, ActivityFailure failure, @Nullable Duration failing) {
        log.error(
                Alerts.ALERT,
                "Top-up {}: releasing its Funding failed ({}){}; calling again, at most hourly."
                        + " Fix wallet-service's Cancel Funding: the next call moves on by itself",
                topUpId,
                failure.getCause() instanceof ApplicationFailure cause
                        ? cause.getType() + ": " + cause.getOriginalMessage()
                        : String.valueOf(failure.getCause()),
                failing == null ? "" : ", still failing after " + failing.toHours() + " hours");
    }
}
