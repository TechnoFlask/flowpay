package io.github.technoflask.flowpay.payment.topup.workflow;

import io.github.technoflask.flowpay.payment.topup.domain.ManualSettlement;
import io.temporal.workflow.QueryMethod;
import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.UpdateMethod;
import io.temporal.workflow.UpdateValidatorMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;
import java.time.Duration;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * One Top-up's saga (ADR-0013, S-19, S-20); its workflow id is the Top-up id. Its ways in, by kind
 * of Temporal message:
 *
 * <ul>
 *   <li>{@link #run}, the workflow itself: Open Funding, the PaymentIntent, wait for payment (or
 *       the timeout), FundWallet or cancel;
 *   <li>{@link #awaitStart}, an Update: the request handler's "tell me when you have the {@code
 *       client_secret}, a refusal or a failure" (S-19.1), sent together with the start;
 *   <li>{@link #paymentSucceeded} and {@link #paymentCanceled}, Signals: Stripe's news, one signal
 *       per meaning, sent by the webhook (S-20.1);
 *   <li>{@link #refundSucceeded}, {@link #refundFailed} and {@link #refundCanceled}, Signals: the
 *       same for the refund (S-21.12);
 *   <li>{@link #retryRefund} and {@link #settleRefundManually}, Updates: an operator's decision for
 *       a refund held REFUND_NEEDS_ATTENTION (S-21.14). Updates, not Signals, so a Top-up that
 *       isn't holding is rejected, and the caller hears back once the row has moved;
 *   <li>{@link #clientSecret}, a Query: what {@code GET /v1/top-ups/{id}} reads (S-19.8).
 * </ul>
 *
 * <p>Names are pinned, so renaming a Java method never breaks a running workflow.
 */
@WorkflowInterface
public interface TopUpWorkflow {

    /** The task queue payment-service's worker polls for its workflows and activities. */
    String TASK_QUEUE = "payment";

    @WorkflowMethod(name = "TopUp")
    void run(Input input);

    /**
     * Waits until the Top-up has a {@code client_secret} or was refused, and returns which. Safe to
     * send again: it answers from the workflow's state.
     */
    @UpdateMethod(name = "AwaitStart")
    StartOutcome awaitStart();

    /** The card was charged. A {@code pi_} that isn't this Top-up's is ignored; so is a repeat. */
    @SignalMethod(name = "PaymentSucceeded")
    void paymentSucceeded(PaymentSucceeded event);

    /**
     * The PaymentIntent was cancelled at Stripe: the same confirmation our own cancel would get, so
     * no Stripe call follows (S-18.10). A {@code pi_} that isn't this Top-up's is ignored; so is a
     * repeat.
     */
    @SignalMethod(name = "PaymentCanceled")
    void paymentCanceled(PaymentCanceled event);

    /** Stripe sent the refund to the card's bank. A {@code re_} that isn't ours is ignored. */
    @SignalMethod(name = "RefundSucceeded")
    void refundSucceeded(RefundSucceeded event);

    /**
     * The card's bank returned the refund; the money is in our Stripe balance. Can follow a
     * success, up to 30 days later: usually after the workflow has ended, when the webhook records
     * it on the row instead.
     */
    @SignalMethod(name = "RefundFailed")
    void refundFailed(RefundFailed event);

    /** A human cancelled the refund from Stripe's dashboard (S-21.8). */
    @SignalMethod(name = "RefundCanceled")
    void refundCanceled(RefundCanceled event);

    /**
     * Retries a held refund: back to REFUNDING, and the refund runs again. Returns once the row has
     * moved (or the retry broke again and holds anew).
     */
    @UpdateMethod(name = "RetryRefund")
    void retryRefund();

    /** Rejects a retry unless the refund is held and no decision is being acted on. */
    @UpdateValidatorMethod(updateName = "RetryRefund")
    void validateRetryRefund();

    /**
     * Records that an operator paid the held refund back outside Stripe: REFUNDED_MANUALLY. Returns
     * once the row has moved (or the move broke, and it holds anew).
     */
    @UpdateMethod(name = "SettleRefundManually")
    void settleRefundManually(ManualSettlement settlement);

    /** Rejects a settlement unless the refund is held and no decision is being acted on. */
    @UpdateValidatorMethod(updateName = "SettleRefundManually")
    void validateSettleRefundManually(ManualSettlement settlement);

    /** The {@code client_secret} while the Top-up can be paid; else null. */
    @QueryMethod(name = "ClientSecret")
    @Nullable String clientSecret();

    /**
     * @param amount a plain decimal string, as amounts travel between services (ADR-0004)
     * @param paymentWindow how long the Customer has to pay, fixed when the workflow starts
     *     (S-25.5). Null in a workflow started before the field existed: it gets {@link
     *     PaymentWindow#DEFAULT}, the constant it was started with.
     */
    record Input(
            UUID topUpId,
            UUID customerId,
            String amount,
            String currency,
            @Nullable Duration paymentWindow) {

        Duration paymentWindowOrDefault() {
            return paymentWindow != null ? paymentWindow : PaymentWindow.DEFAULT;
        }
    }

    /**
     * Exactly one of the three: a {@code clientSecret}, a {@code refusalReason}, or {@code failed}
     * (S-20.5).
     */
    record StartOutcome(
            @Nullable String clientSecret, @Nullable String refusalReason, boolean failed) {

        static StartOutcome awaitingPayment(String clientSecret) {
            return new StartOutcome(clientSecret, null, false);
        }

        static StartOutcome refused(String reason) {
            return new StartOutcome(null, reason, false);
        }

        static StartOutcome failure() {
            return new StartOutcome(null, null, true);
        }
    }

    record PaymentSucceeded(String paymentIntentId) {}

    record PaymentCanceled(String paymentIntentId) {}

    record RefundSucceeded(String refundId) {}

    /**
     * @param failureReason Stripe's words, for the alert only (S-21.3)
     */
    record RefundFailed(String refundId, @Nullable String failureReason) {}

    record RefundCanceled(String refundId) {}
}
