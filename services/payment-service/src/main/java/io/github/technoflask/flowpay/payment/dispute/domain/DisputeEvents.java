package io.github.technoflask.flowpay.payment.dispute.domain;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentEvents;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * The payment provider's dispute webhooks, on their own endpoint with their own signing secret. The
 * adapter checks the signature and maps the provider's statuses to ours (S-22.6), so nothing past
 * it knows Stripe's vocabulary. Signature failures are the top-up endpoint's exceptions: the same
 * failure, answered the same way.
 */
public interface DisputeEvents {

    /**
     * Verifies the webhook and reads it.
     *
     * @param payload the request body exactly as received: the signature covers these bytes
     * @param signature the provider's signature header
     * @throws PaymentEvents.InvalidSignatureException if the signature is wrong or too old
     * @throws PaymentEvents.NotConfiguredException if we have no signing secret
     */
    DisputeEvent verify(String payload, @Nullable String signature);

    /** A verified event. {@code eventId} is the provider's ({@code evt_…}), unique per event. */
    sealed interface DisputeEvent {
        String eventId();

        /** The provider's own name for it, for the event log. */
        String type();
    }

    /**
     * A dispute was opened or closed. Each event carries the whole dispute as it stands, so the
     * workflow acts on the latest status whatever order the events arrive in (S-22.4).
     *
     * @param paymentIntentId the payment disputed, which finds the Top-up; null if it names none
     * @param amount null if the provider's currency isn't one FlowPay holds
     * @param amountAsSent the provider's amount and currency as they came, for an alert
     * @param reason the provider's reason, as sent
     * @param evidenceDueBy the provider's deadline for evidence, if it gives one
     * @param status ours; null if the provider sent one our mapping doesn't know
     * @param statusAsSent the provider's status as it came, for an alert
     * @param openedAt when the provider opened the dispute
     */
    record DisputeChanged(
            String eventId,
            String type,
            String disputeId,
            @Nullable String paymentIntentId,
            @Nullable Money amount,
            String amountAsSent,
            String reason,
            @Nullable Instant evidenceDueBy,
            @Nullable DisputeStatus status,
            String statusAsSent,
            Instant openedAt)
            implements DisputeEvent {}

    /**
     * An event the top-up endpoint handles, ticked on this endpoint by mistake in the provider's
     * dashboard. Not handled here: a human fixes the subscription.
     */
    record MisroutedEvent(String eventId, String type, @Nullable String paymentIntentId)
            implements DisputeEvent {}

    /**
     * A dispute event that carries no dispute. Resending it would bring the same, so it isn't
     * refused; a human looks.
     */
    record UnreadableEvent(String eventId, String type) implements DisputeEvent {}

    /**
     * Any other event, such as {@code charge.dispute.updated}: the workflow's own fetch (S-22.7)
     * catches what it would announce. Logged and answered 200.
     */
    record OtherEvent(String eventId, String type, @Nullable String paymentIntentId)
            implements DisputeEvent {}
}
