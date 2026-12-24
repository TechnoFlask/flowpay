package io.github.technoflask.flowpay.payment.topup.domain;

import java.time.Duration;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The workflow that runs a Top-up, as the request handler sees it (S-19.1): start it or attach to
 * it, and ask it for the {@code client_secret}. Temporal is one adapter; the use cases don't know
 * it.
 */
public interface TopUpSaga {

    /**
     * Starts the Top-up's workflow, or attaches to the one already running with its id, and waits
     * up to {@code wait} for it to have a {@code client_secret}, a refusal or a failure.
     *
     * @throws UnavailableException if the workflow engine can't be reached. The workflow may have
     *     started all the same (only the answer was lost), so the Top-up mustn't be marked FAILED;
     *     asking again joins it
     */
    StartAnswer startOrAttach(TopUp topUp, Duration wait);

    /**
     * The {@code client_secret} while the workflow is awaiting payment; null before it has one,
     * after payment, or if no workflow runs for the id.
     */
    @Nullable String clientSecret(UUID topUpId);

    /**
     * Gives the Top-up's workflow the provider's news (S-20.1). Safe to repeat: the workflow
     * ignores a second outcome and a {@code pi_} that isn't its own.
     *
     * @return false if no workflow is running for it any more (finished, or past retention)
     * @throws UnavailableException if the workflow engine can't be reached; worth retrying
     */
    boolean tell(UUID topUpId, PaymentEvents.Change change, String paymentIntentId);

    /**
     * Gives the Top-up's workflow the provider's news about its refund (S-21.12). Safe to repeat:
     * the workflow keeps the most final answer per refund.
     *
     * @return false if no workflow is running for it any more
     * @throws UnavailableException if the workflow engine can't be reached; worth retrying
     */
    boolean tellRefund(
            UUID topUpId,
            PaymentEvents.RefundChange change,
            String refundId,
            @Nullable String failureReason);

    /**
     * Gives the Top-up's workflow an operator's decision for a refund it holds
     * REFUND_NEEDS_ATTENTION (S-21.14), and waits until the workflow has moved the row.
     *
     * @return false if the workflow isn't holding a refund (or isn't running): nothing was done
     * @throws UnavailableException if the workflow engine can't be reached; worth retrying
     */
    boolean decideHeldRefund(UUID topUpId, HeldRefundDecision decision);

    /**
     * Brings back a workflow that died (failed, terminated or timed out): it carries on from the
     * step it stopped at. Safe to repeat.
     *
     * @return false if it didn't die: it is running, it completed, or none is remembered
     * @throws UnavailableException if the workflow engine can't be reached; worth retrying
     */
    boolean recover(UUID topUpId);

    /** What an operator may decide for a held refund. */
    sealed interface HeldRefundDecision {

        /** Back to REFUNDING, and the refund runs again. */
        record Retry() implements HeldRefundDecision {}

        /** The Customer was paid outside Stripe: REFUNDED_MANUALLY. */
        record SettleManually(ManualSettlement settlement) implements HeldRefundDecision {}
    }

    /** The workflow engine can't be reached right now. */
    class UnavailableException extends RuntimeException {
        public UnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** What the workflow answered within the wait. */
    sealed interface StartAnswer {}

    /** A PaymentIntent exists; the browser confirms it with this secret. */
    record AwaitingPayment(String clientSecret) implements StartAnswer {}

    /** Open Funding refused it, before any PaymentIntent. */
    record Refused(String reason) implements StartAnswer {}

    /** The PaymentIntent couldn't be created; the workflow released the Funding (S-20.5). */
    record Failed() implements StartAnswer {}

    /** No answer within the wait; the workflow carries on. */
    record StillWorking() implements StartAnswer {}
}
