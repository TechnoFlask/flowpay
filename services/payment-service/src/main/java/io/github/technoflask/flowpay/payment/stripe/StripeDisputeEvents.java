package io.github.technoflask.flowpay.payment.stripe;

import com.stripe.model.Dispute;
import com.stripe.model.Event;
import com.stripe.model.StripeObject;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeEvents;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus;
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
 *       with Stripe's status mapped to ours ({@link #status});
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
        if (StripeWebhooks.isDisputeType(type) && object instanceof Dispute dispute) {
            return changed(event, dispute);
        }
        if (StripeWebhooks.isTopUpType(type)) {
            return new MisroutedEvent(event.getId(), type, StripeWebhooks.paymentIntentOf(object));
        }
        return new OtherEvent(event.getId(), type, StripeWebhooks.paymentIntentOf(object));
    }

    /**
     * Stripe's ten statuses in ours (S-22.6); null for one Stripe adds later, which a human maps
     * (adding an enum value is a backward-compatible change for Stripe, so it can come
     * unannounced).
     */
    static @Nullable DisputeStatus status(@Nullable String stripeStatus) {
        return switch (String.valueOf(stripeStatus)) {
            case "warning_needs_response", "warning_under_review" -> DisputeStatus.INQUIRY;
            case "needs_response", "under_review", "appeal_needs_response", "appeal_under_review" ->
                    DisputeStatus.OPEN;
            case "won" -> DisputeStatus.WON;
            case "lost" -> DisputeStatus.LOST;
            case "warning_closed", "prevented" -> DisputeStatus.DROPPED;
            default -> null;
        };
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
                status(dispute.getStatus()),
                String.valueOf(dispute.getStatus()),
                Instant.ofEpochSecond(created));
    }

    private static @Nullable Instant evidenceDueBy(Dispute dispute) {
        Dispute.EvidenceDetails details = dispute.getEvidenceDetails();
        Long dueBy = details == null ? null : details.getDueBy();
        return dueBy == null ? null : Instant.ofEpochSecond(dueBy);
    }
}
