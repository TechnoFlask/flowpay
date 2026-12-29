package io.github.technoflask.flowpay.payment.topup.workflow;

import io.github.technoflask.flowpay.payment.shared.workflow.ActivityFailures;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.PaymentIntent;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.PaymentStatus;
import io.github.technoflask.flowpay.platform.Alerts;
import io.temporal.failure.ActivityFailure;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * Waiting for the Customer to pay, until Stripe's answer is final: SUCCEEDED or CANCELED, never
 * anything else.
 *
 * <p>The Customer has the workflow's {@link PaymentWindow}. A {@code paymentSucceeded} or {@code
 * paymentCanceled} signal is Stripe's own news and ends any wait here; otherwise the timer fires
 * and we ask Stripe to cancel, and Stripe's answer decides:
 *
 * <ul>
 *   <li>processing: money in flight can't be cancelled, so ask again on {@link StatusPolling}'s
 *       schedule, for as long as it takes;
 *   <li>unpaid again (the processing payment failed): back to the cancel;
 *   <li>the question itself breaks, or a cancel answers "unpaid", which makes no sense: alert and
 *       ask again on {@link BrokenCall}'s schedule. Never close: the Customer may still pay, and
 *       only a live workflow can hear it and fund the Wallet.
 * </ul>
 *
 * <p>Also answers the {@code clientSecret} query, which is only offered while the Customer can
 * still pay.
 */
@RequiredArgsConstructor
final class PaymentSettlement {

    /** Not Lombok's @Slf4j: this logger stays quiet while the workflow replays. */
    private static final Logger log = Workflow.getLogger(PaymentSettlement.class);

    /**
     * Counts payments we had to find out about ourselves. One can be innocent (paid in the window's
     * last second); several within an hour mean Stripe's webhooks aren't reaching us.
     */
    static final String WEBHOOK_MISSED = "top_up_payment_webhook_missed";

    private final PaymentActivities payments;

    private @Nullable String paymentIntentId;
    private @Nullable String clientSecret;

    /**
     * The signals' news, which ends any wait: the {@code pi_} ids Stripe called paid or cancelled.
     * Kept by id, not checked on arrival, because it can come before {@link #open}: a recovered
     * workflow hears it while still replaying.
     */
    private final Set<String> paid = new HashSet<>();

    private final Set<String> canceled = new HashSet<>();

    /** True from the PaymentIntent until the wait for payment ends. */
    private boolean payable;

    /** What to ask Stripe next. */
    private enum Question {
        CANCEL,
        STATUS
    }

    /** The PaymentIntent exists: the Customer may pay from now on. */
    void open(PaymentIntent intent) {
        paymentIntentId = intent.id();
        clientSecret = intent.clientSecret();
        payable = true;
    }

    /** The signal: Stripe says the payment succeeded. Ignored for another PaymentIntent. */
    void succeeded(String eventPaymentIntentId) {
        paid.add(eventPaymentIntentId);
        warnIfNotOurs(eventPaymentIntentId, "payment");
    }

    /** The signal: Stripe says the PaymentIntent was cancelled. Ignored for another one. */
    void canceled(String eventPaymentIntentId) {
        canceled.add(eventPaymentIntentId);
        warnIfNotOurs(eventPaymentIntentId, "cancellation");
    }

    /** The client secret while the Customer can still pay, else null. */
    @Nullable String clientSecret() {
        return payable && !hasNews() ? clientSecret : null;
    }

    /**
     * Waits out the window, then settles the payment: SUCCEEDED or CANCELED.
     *
     * @param window from the workflow's input: recorded in history, so a replay waits the same
     */
    PaymentStatus settle(UUID topUpId, Duration window) {
        String pi = requirePaymentIntent();
        Workflow.await(window, this::hasNews);
        PaymentStatus settled = hasNews() ? news() : askUntilSettled(topUpId, pi);
        payable = false;
        return settled;
    }

    private PaymentStatus askUntilSettled(UUID topUpId, String pi) {
        StatusPolling polling = new StatusPolling();
        boolean alertDue = false;
        BrokenCall broken = new BrokenCall();
        Question question = Question.CANCEL;
        while (!hasNews()) {
            String problem;
            try {
                PaymentStatus status = ask(question, pi);
                if (status == PaymentStatus.SUCCEEDED) {
                    noteMissedWebhook(topUpId, pi);
                    return status;
                }
                if (status == PaymentStatus.CANCELED) {
                    return status;
                }
                if (status == PaymentStatus.PROCESSING) {
                    if (alertDue) {
                        alertStillProcessing(topUpId, pi, polling.checks());
                    }
                    Workflow.await(polling.nextWait(), this::hasNews);
                    alertDue = polling.checked();
                    broken = new BrokenCall();
                    question = Question.STATUS;
                    continue;
                }
                if (question == Question.STATUS) {
                    // The processing payment failed and the PaymentIntent is open again.
                    question = Question.CANCEL;
                    continue;
                }
                problem = "Stripe accepted no cancel but says it is unpaid";
            } catch (ActivityFailure e) {
                problem = ActivityFailures.describe(e);
            }
            if (broken.failed()) {
                log.error(
                        Alerts.ALERT,
                        "Top-up {}: asking Stripe to settle PaymentIntent {} failed ({}){}; asking"
                                + " again, at most hourly. The Customer may still pay, and is"
                                + " funded if they do. Fix the cause: the next call moves on by"
                                + " itself",
                        topUpId,
                        pi,
                        problem,
                        broken.failingFor());
            }
            Workflow.await(broken.nextWait(), this::hasNews);
        }
        return news();
    }

    private PaymentStatus ask(Question question, String pi) {
        return switch (question) {
            case CANCEL -> payments.cancelPaymentIntent(pi);
            case STATUS -> payments.paymentStatus(pi);
        };
    }

    /** Stripe's answer says paid; the webhook that should have said so hasn't come. */
    private void noteMissedWebhook(UUID topUpId, String pi) {
        if (isPaid()) {
            return;
        }
        log.warn(
                "Top-up {}: PaymentIntent {} was paid, but no webhook told us. If it keeps"
                        + " happening, check the signing secret and the endpoint in Stripe",
                topUpId,
                pi);
        // The workflow's own scope: it doesn't count again when the workflow replays.
        Workflow.getMetricsScope().counter(WEBHOOK_MISSED).inc(1);
    }

    private static void alertStillProcessing(UUID topUpId, String pi, int checks) {
        log.error(
                Alerts.ALERT,
                "Top-up {}: PaymentIntent {} still processing after {} checks; still checking"
                        + " hourly. Look it up in Stripe",
                topUpId,
                pi,
                checks);
    }

    /** Stripe has told us the outcome. */
    private boolean hasNews() {
        return isPaid() || canceled.contains(paymentIntentId);
    }

    private boolean isPaid() {
        return paid.contains(paymentIntentId);
    }

    /** What Stripe told us; call only after {@link #hasNews}. A charge outweighs a cancel. */
    private PaymentStatus news() {
        return isPaid() ? PaymentStatus.SUCCEEDED : PaymentStatus.CANCELED;
    }

    private void warnIfNotOurs(String eventPaymentIntentId, String what) {
        if (paymentIntentId != null && !paymentIntentId.equals(eventPaymentIntentId)) {
            log.warn(
                    "Ignored a {} for {}: this Top-up's PaymentIntent is {}",
                    what,
                    eventPaymentIntentId,
                    paymentIntentId);
        }
    }

    private String requirePaymentIntent() {
        if (paymentIntentId == null) {
            throw new IllegalStateException("settle() before open()");
        }
        return paymentIntentId;
    }
}
