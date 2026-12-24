package io.github.technoflask.flowpay.payment.topup.workflow;

import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.Refund;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.RefundStatus;
import io.github.technoflask.flowpay.platform.Alerts;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.ApplicationFailure;
import io.temporal.workflow.Workflow;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * The saga's compensation for the card charge: the Wallet wasn't funded after Stripe took the
 * money, so give it back.
 *
 * <ol>
 *   <li>REFUNDING, with the reason the Wallet wasn't funded.
 *   <li>Refund in full. Idempotent on the top-up id, and a charge already refunded is adopted. A
 *       disputed charge ends DISPUTED without a refund; a refund Stripe refuses ends REFUND_FAILED.
 *   <li>Wait until the refund is no longer pending: a webhook ends the wait, and {@link
 *       StatusPolling} asks Stripe in case one was lost.
 *   <li>REFUNDED, or REFUND_FAILED and an alert.
 * </ol>
 *
 * <p>Each named outcome ends inside it. Anything else (an activity failing in a way nobody planned
 * for) is thrown, and {@link RefundAttention} holds the Top-up for an operator.
 *
 * <p>A succeeded refund can still fail, up to 30 days later. The workflow doesn't wait for that: it
 * ends, and Stripe's webhook records the failure on the row, with the nightly reconciliation behind
 * it. The one failure nobody else would record is one the workflow heard while it was still open;
 * {@link #recordFailureAlreadyHeard} is the last thing it does.
 */
@RequiredArgsConstructor
final class RefundCompensation {

    /** Not Lombok's @Slf4j: this logger stays quiet while the workflow replays. */
    private static final Logger log = Workflow.getLogger(RefundCompensation.class);

    private final PaymentActivities payments;
    private final TopUpActivities topUps;
    private final RefundNews news;

    /** The refund the Top-up is REFUNDED with, for {@link #recordFailureAlreadyHeard}. */
    private @Nullable String refundedWith;

    /** Refunds the charge on {@code paymentIntentId} and records how the refund ended. */
    void compensate(UUID topUpId, String paymentIntentId, String walletDeclineReason) {
        topUps.refunding(topUpId, walletDeclineReason);
        refund(topUpId, paymentIntentId);
    }

    /**
     * Steps 2 to 4, for a Top-up already REFUNDING: what an operator's retry runs again after
     * {@link RefundAttention} has moved the row back.
     */
    void refund(UUID topUpId, String paymentIntentId) {
        Refund requested = request(topUpId, paymentIntentId);
        if (requested == null) {
            return;
        }
        Refund outcome = awaitOutcome(topUpId, requested);
        if (outcome.status() == RefundStatus.SUCCEEDED) {
            topUps.refunded(topUpId, outcome.id());
            refundedWith = outcome.id();
            return;
        }
        topUps.refundFailed(topUpId, outcome.id());
        alertFailed(topUpId, outcome);
    }

    /**
     * If Stripe said the refund failed after all while the workflow was still open (its release
     * still calling, say), records it: the webhook handed that news to the workflow, not to the
     * row. No wait: only what was already heard.
     */
    void recordFailureAlreadyHeard(UUID topUpId) {
        if (refundedWith != null && news.hasFailed(refundedWith)) {
            topUps.refundFailedAfterSuccess(topUpId);
            alertFailed(topUpId, news.about(refundedWith));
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
                                + " Customer's money is in our Stripe balance: check Stripe first"
                                + " for another refund, then pay it back by hand and mark it"
                                + " REFUNDED_MANUALLY",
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
                        + " Stripe balance: check Stripe first for another refund, then pay it back"
                        + " by hand and mark it REFUNDED_MANUALLY",
                topUpId,
                refund.id(),
                refund.status(),
                refund.failureReason());
    }
}
