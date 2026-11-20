package io.github.technoflask.flowpay.payment.topup.workflow;

import io.temporal.workflow.QueryMethod;
import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.UpdateMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * One Top-up's saga (ADR-0013, S-19); its workflow id is the Top-up id. Four ways in, one per kind
 * of Temporal message:
 *
 * <ul>
 *   <li>{@link #run}, the workflow itself: Open Funding, the PaymentIntent, wait for payment,
 *       FundWallet;
 *   <li>{@link #awaitStart}, an Update: the request handler's "tell me when you have the {@code
 *       client_secret} or a refusal" (S-19.1), sent together with the start;
 *   <li>{@link #paymentSucceeded}, a Signal: Stripe's news that the card was charged (from #52's
 *       webhook; tests send it directly, S-19.7);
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

    /** The {@code client_secret} while the Top-up can be paid; else null. */
    @QueryMethod(name = "ClientSecret")
    @Nullable String clientSecret();

    /**
     * @param amount a plain decimal string, as amounts travel between services (ADR-0004)
     */
    record Input(UUID topUpId, UUID customerId, String amount, String currency) {}

    /** Exactly one of the two is set. */
    record StartOutcome(@Nullable String clientSecret, @Nullable String refusalReason) {

        static StartOutcome awaitingPayment(String clientSecret) {
            return new StartOutcome(clientSecret, null);
        }

        static StartOutcome refused(String reason) {
            return new StartOutcome(null, reason);
        }
    }

    record PaymentSucceeded(String paymentIntentId) {}
}
