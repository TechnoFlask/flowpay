package io.github.technoflask.flowpay.payment.topup.workflow;

import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.Refund;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.RefundStatus;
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
 * The saga's compensation for the card charge (S-21): the Wallet declined the money after Stripe
 * took it, so give it back.
 *
 * <ol>
 *   <li>REFUNDING, with the Wallet's decline reason.
 *   <li>Refund in full. Idempotent on the top-up id, and a charge already refunded is adopted
 *       (S-21.4). A disputed charge ends DISPUTED without a refund (S-21.5); a refund Stripe
 *       refuses ends REFUND_FAILED.
 *   <li>Wait until the refund is no longer pending: a webhook ends the wait, and {@link
 *       StatusPolling} asks Stripe in case one was lost (S-21.7).
 *   <li>REFUNDED, or REFUND_FAILED and an alert.
 * </ol>
 *
 * <p>Each named outcome ends inside it. Anything else (an activity failing in a way nobody planned
 * for) is thrown, and {@link RefundAttention} holds the Top-up for an operator (S-21.14).
 *
 * <p>{@link #compensate} ends there, so the saga can go on to the next compensation. A succeeded
 * refund can still fail later, so the workflow then calls {@link #watchForLateFailure}: aftercare,
 * not part of undoing the charge.
 */
@RequiredArgsConstructor
final class RefundCompensation {

    /** Not Lombok's @Slf4j: this logger stays quiet while the workflow replays. */
    private static final Logger log = Workflow.getLogger(RefundCompensation.class);

    /**
     * How long a succeeded refund is watched: Stripe says a card refund can fail up to 30 days
     * later, counted from the later of its two starting points, the success (S-21.6).
     */
    static final Duration LATE_FAILURE_WINDOW = Duration.ofDays(30);

    private final PaymentActivities payments;
    private final TopUpActivities topUps;
    private final RefundNews news;

    /** The refund once Stripe said it succeeded; what {@link #watchForLateFailure} watches. */
    private @Nullable Refund succeeded;

    /** Refunds the charge on {@code paymentIntentId} and records how the refund ended. */
    void compensate(UUID topUpId, String paymentIntentId, String walletDeclineReason) {
        topUps.refunding(topUpId, walletDeclineReason);
        refund(topUpId, paymentIntentId);
    }

    /**
     * Steps 2 to 4, for a Top-up already REFUNDING: what an operator's retry runs again after
     * {@link RefundAttention} has moved the row back (S-21.14).
     */
    void refund(UUID topUpId, String paymentIntentId) {
        Refund requested = request(topUpId, paymentIntentId);
        if (requested == null) {
            return;
        }
        Refund outcome = awaitOutcome(topUpId, requested);
        if (outcome.status() == RefundStatus.SUCCEEDED) {
            topUps.refunded(topUpId, outcome.id());
            succeeded = outcome;
            return;
        }
        topUps.refundFailed(topUpId, outcome.id());
        alertFailed(topUpId, outcome);
    }

    /**
     * After a success, wait {@link #LATE_FAILURE_WINDOW} for a {@code refund.failed}, then ask
     * Stripe once more in case its webhook was lost. A later failure finds the workflow closed and
     * the webhook records it (S-21.10). Does nothing if the refund didn't succeed.
     */
    void watchForLateFailure(UUID topUpId) {
        if (succeeded == null) {
            return;
        }
        String re = succeeded.id();
        boolean told = Workflow.await(LATE_FAILURE_WINDOW, () -> news.hasFailed(re));
        Refund last = told ? news.about(re) : payments.refundStatus(re);
        if (RefundNews.isFailure(last)) {
            topUps.refundFailedAfterSuccess(topUpId);
            alertFailed(topUpId, last);
        }
    }

    /**
     * The refund Stripe made (or had made already); null when there is none and the Top-up has
     * already ended: DISPUTED, or REFUND_FAILED because Stripe refused our request.
     */
    private @Nullable Refund request(UUID topUpId, String pi) {
        try {
            return payments.refund(topUpId, pi);
        } catch (ActivityFailure e) {
            if (!(e.getCause() instanceof ApplicationFailure failure)) {
                throw e;
            }
            if (PaymentActivitiesImpl.CHARGE_DISPUTED.equals(failure.getType())) {
                topUps.disputed(topUpId);
                log.error(
                        Alerts.ALERT,
                        "Top-up {}: the charge on {} is disputed, so it was not refunded; the"
                                + " Top-up is DISPUTED. Don't pay the Customer by hand: the dispute"
                                + " is bringing the money back",
                        topUpId,
                        pi);
                return null;
            }
            if (PaymentActivitiesImpl.PAYMENT_GATEWAY_REJECTED.equals(failure.getType())) {
                topUps.refundFailed(topUpId, null);
                log.error(
                        Alerts.ALERT,
                        "Top-up {}: Stripe refused to refund {} ({}); REFUND_FAILED. The"
                                + " Customer's money is in our Stripe balance: pay it back by hand",
                        topUpId,
                        pi,
                        failure.getOriginalMessage());
                return null;
            }
            throw e;
        }
    }

    /** Waits until the refund is no longer pending: webhook news first, Stripe when it's quiet. */
    private Refund awaitOutcome(UUID topUpId, Refund requested) {
        String re = requested.id();
        Refund latest = news.latest(requested);
        StatusPolling polling = new StatusPolling();
        while (latest.status() == RefundStatus.PENDING) {
            Workflow.await(polling.nextWait(), () -> news.isDecided(re));
            boolean alertDue = polling.checked();
            latest = news.isDecided(re) ? news.about(re) : payments.refundStatus(re);
            if (latest.status() == RefundStatus.PENDING && alertDue) {
                log.error(
                        Alerts.ALERT,
                        "Top-up {}: refund {} still pending after {} checks; still checking"
                                + " hourly. A pending card refund usually means our Stripe balance"
                                + " can't cover it",
                        topUpId,
                        re,
                        polling.checks());
            }
        }
        return latest;
    }

    private static void alertFailed(UUID topUpId, Refund refund) {
        log.error(
                Alerts.ALERT,
                "Top-up {}: refund {} ended {} ({}); REFUND_FAILED. The Customer's money is in our"
                        + " Stripe balance: pay it back by hand, then mark it REFUNDED_MANUALLY",
                topUpId,
                refund.id(),
                refund.status(),
                refund.failureReason());
    }
}
