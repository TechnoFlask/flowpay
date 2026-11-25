package io.github.technoflask.flowpay.payment.topup.domain;

import io.github.technoflask.flowpay.money.Money;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The payment provider's webhooks, as the top-up needs them (S-20.1): the incoming twin of {@link
 * PaymentGateway}. The adapter checks the provider's signature and translates its event types into
 * ours, so nothing past it knows Stripe's vocabulary.
 */
public interface PaymentEvents {

    /**
     * Verifies the webhook and reads it.
     *
     * @param payload the request body exactly as received: the signature covers these bytes
     * @param signature the provider's signature header
     * @throws InvalidSignatureException if the signature is wrong or too old
     * @throws NotConfiguredException if we have no signing secret: our failure, not the sender's
     */
    PaymentEvent verify(String payload, @Nullable String signature);

    /** A verified event. {@code eventId} is the provider's ({@code evt_…}), unique per event. */
    sealed interface PaymentEvent {
        String eventId();

        /** The provider's own name for it, for the event log. */
        String type();
    }

    /**
     * A payment changed: it succeeded or was cancelled. The rest is what the consistency check
     * compares against the Top-up (S-16.10).
     *
     * @param topUpId from the PaymentIntent's metadata; null if absent or not a uuid
     * @param amount null if the provider's currency isn't one FlowPay holds
     * @param amountAsSent the provider's amount and currency as they came, for an alert
     */
    record PaymentChanged(
            String eventId,
            String type,
            Change change,
            String paymentIntentId,
            @Nullable UUID topUpId,
            @Nullable Money amount,
            String amountAsSent)
            implements PaymentEvent {}

    enum Change {
        SUCCEEDED,
        CANCELED
    }

    /**
     * Any other event: refunds and disputes until #53/#54 give them a meaning, or a type we never
     * subscribed to. Logged and answered 200.
     *
     * @param paymentIntentId the {@code pi_} it refers to, if it names one
     */
    record OtherEvent(String eventId, String type, @Nullable String paymentIntentId)
            implements PaymentEvent {}

    /** Not from the provider, or replayed: refused, nothing done. */
    class InvalidSignatureException extends RuntimeException {
        public InvalidSignatureException(String message, @Nullable Throwable cause) {
            super(message, cause);
        }
    }

    /** We can't verify anything: our misconfiguration. */
    class NotConfiguredException extends RuntimeException {
        public NotConfiguredException(String message) {
            super(message);
        }
    }
}
