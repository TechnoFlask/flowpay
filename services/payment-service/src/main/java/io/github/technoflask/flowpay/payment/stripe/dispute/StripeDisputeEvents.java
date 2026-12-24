package io.github.technoflask.flowpay.payment.stripe.dispute;

import com.stripe.model.Dispute;
import com.stripe.model.Event;
import com.stripe.model.StripeObject;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeEvents;
import io.github.technoflask.flowpay.payment.stripe.StripeDisputeStatuses;
import io.github.technoflask.flowpay.payment.stripe.StripeProperties;
import io.github.technoflask.flowpay.payment.stripe.StripeWebhooks;
import java.time.Instant;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * {@link DisputeEvents} on Stripe's dispute endpoint, verified with that endpoint's own signing
 * secret ({@link StripeWebhooks#verify}):
 *
 * <ul>
 *   <li>{@code charge.dispute.created} / {@code charge.dispute.closed} → {@link DisputeChanged},
 *       with Stripe's status mapped to ours ({@link StripeDisputeStatuses}), or {@link
 *       UnreadableEvent} if it carries no dispute;
 *   <li>a type the top-up endpoint handles → {@link MisroutedEvent};
 *   <li>everything else, such as {@code charge.dispute.updated} → {@link OtherEvent}.
 * </ul>
 */
@Component
@RequiredArgsConstructor
class StripeDisputeEvents implements DisputeEvents {

    /** Stripe's catch-all reason, for a dispute that somehow comes without one. */
    private static final String GENERAL = "general";

    private final StripeProperties properties;

    @Override
    public DisputeEvent verify(String payload, @Nullable String signature) {
        Event event =
                StripeWebhooks.verify(
                        payload,
                        signature,
                        properties.disputeWebhookSecret(),
                        properties.webhookTolerance(),
                        "dispute-webhook-secret");
        StripeObject object = StripeWebhooks.object(event);
        String type = event.getType();
        if (StripeWebhooks.isDisputeType(type)) {
            return object instanceof Dispute dispute
                    ? changed(event, dispute)
                    : new UnreadableEvent(event.getId(), type);
        }
        if (StripeWebhooks.isTopUpType(type)) {
            return new MisroutedEvent(event.getId(), type, StripeWebhooks.paymentIntentOf(object));
        }
        return new OtherEvent(event.getId(), type, StripeWebhooks.paymentIntentOf(object));
    }

    private static DisputeChanged changed(Event event, Dispute dispute) {
        Long created = Objects.requireNonNullElse(dispute.getCreated(), event.getCreated());
        return new DisputeChanged(
                event.getId(),
                event.getType(),
                dispute.getId(),
                dispute.getPaymentIntent(),
                StripeWebhooks.money(dispute.getAmount(), dispute.getCurrency()),
                dispute.getAmount() + " " + dispute.getCurrency(),
                Objects.requireNonNullElse(dispute.getReason(), GENERAL),
                evidenceDueBy(dispute),
                StripeDisputeStatuses.ours(dispute.getStatus()),
                String.valueOf(dispute.getStatus()),
                Instant.ofEpochSecond(created));
    }

    private static @Nullable Instant evidenceDueBy(Dispute dispute) {
        Dispute.EvidenceDetails details = dispute.getEvidenceDetails();
        Long dueBy = details == null ? null : details.getDueBy();
        return dueBy == null ? null : Instant.ofEpochSecond(dueBy);
    }
}
