package io.github.technoflask.flowpay.payment.topup.workflow;

import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.PaymentIntent;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.PaymentStatus;
import io.github.technoflask.flowpay.platform.Alerts;
import io.temporal.failure.ApplicationFailure;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * Waiting for the Customer to pay, until Stripe's answer is final: SUCCEEDED or CANCELED, never
 * anything else (S-18.10, S-20.4, S-20.7).
 *
 * <p>The Customer has {@link #PAYMENT_WINDOW}. A {@code paymentSucceeded} or {@code
 * paymentCanceled} signal is Stripe's own news and ends the wait; otherwise the timer fires and we
 * ask Stripe to cancel, and Stripe's answer decides. While Stripe says processing, ask again on
 * {@link StatusPolling}'s schedule, for as long as it takes: money in flight can't be cancelled.
 *
 * <p>Also answers the {@code clientSecret} query, which is only offered while the Customer can
 * still pay.
 */
@RequiredArgsConstructor
final class PaymentSettlement {

    /** Not Lombok's @Slf4j: this logger stays quiet while the workflow replays. */
    private static final Logger log = Workflow.getLogger(PaymentSettlement.class);

    /**
     * How long a Customer has to pay (S-16.9). A constant (S-20.3): a running workflow keeps the
     * timer it started with, so changing this affects only workflows started after the deploy.
     */
    static final Duration PAYMENT_WINDOW = Duration.ofMinutes(5);

    private final PaymentActivities payments;

    private @Nullable String paymentIntentId;
    private @Nullable String clientSecret;

    /** Set by the signals: Stripe's news, which ends any wait. */
    private boolean paid;

    private boolean canceled;

    /** True from the PaymentIntent until the wait for payment ends. */
    private boolean payable;

    /** The PaymentIntent exists: the Customer may pay from now on. */
    void open(PaymentIntent intent) {
        paymentIntentId = intent.id();
        clientSecret = intent.clientSecret();
        payable = true;
    }

    /** The signal: Stripe says the payment succeeded. Ignored for another PaymentIntent. */
    void succeeded(String eventPaymentIntentId) {
        if (isOurs(eventPaymentIntentId, "payment")) {
            paid = true;
        }
    }

    /** The signal: Stripe says the PaymentIntent was cancelled. Ignored for another one. */
    void canceled(String eventPaymentIntentId) {
        if (isOurs(eventPaymentIntentId, "cancellation")) {
            canceled = true;
        }
    }

    /** The client secret while the Customer can still pay, else null. */
    @Nullable String clientSecret() {
        return payable && !paid && !canceled ? clientSecret : null;
    }

    /** Waits out the window, then settles the payment: SUCCEEDED or CANCELED. */
    PaymentStatus settle(UUID topUpId) {
        String pi = requirePaymentIntent();
        Workflow.await(PAYMENT_WINDOW, () -> paid || canceled);
        PaymentStatus status = signalled();
        if (status == null) {
            status = payments.cancelPaymentIntent(pi);
        }
        StatusPolling polling = new StatusPolling();
        while (status == PaymentStatus.PROCESSING || status == PaymentStatus.AWAITING_CUSTOMER) {
            if (status == PaymentStatus.AWAITING_CUSTOMER) {
                // The processing payment failed and the PaymentIntent is open again: the cancel
                // path, whose answer is final unless the Customer is paying right now.
                status = payments.cancelPaymentIntent(pi);
                if (status == PaymentStatus.AWAITING_CUSTOMER) {
                    throw ApplicationFailure.newNonRetryableFailure(
                            "Stripe accepted no cancel for " + pi + " but says it is unpaid",
                            "UnexpectedPaymentStatus");
                }
                continue;
            }
            Workflow.await(polling.nextWait(), () -> paid || canceled);
            boolean alertDue = polling.checked();
            PaymentStatus news = signalled();
            status = news != null ? news : payments.paymentStatus(pi);
            if (status == PaymentStatus.PROCESSING && alertDue) {
                log.error(
                        Alerts.ALERT,
                        "Top-up {}: PaymentIntent {} still processing after {} checks; still"
                                + " checking hourly. Look it up in Stripe",
                        topUpId,
                        pi,
                        polling.checks());
            }
        }
        payable = false;
        return status;
    }

    /** What the signals said, or null if Stripe hasn't told us anything. */
    private @Nullable PaymentStatus signalled() {
        if (paid) {
            return PaymentStatus.SUCCEEDED;
        }
        return canceled ? PaymentStatus.CANCELED : null;
    }

    private boolean isOurs(String eventPaymentIntentId, String what) {
        if (eventPaymentIntentId.equals(paymentIntentId)) {
            return true;
        }
        log.warn(
                "Ignored a {} for {}: this Top-up's PaymentIntent is {}",
                what,
                eventPaymentIntentId,
                paymentIntentId);
        return false;
    }

    private String requirePaymentIntent() {
        if (paymentIntentId == null) {
            throw new IllegalStateException("settle() before open()");
        }
        return paymentIntentId;
    }
}
