package io.github.technoflask.flowpay.payment.stripe;

import com.stripe.model.Event;
import com.stripe.model.PaymentIntent;
import com.stripe.model.Refund;
import com.stripe.model.StripeObject;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentEvents;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentEvents.RefundChange;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentEvents.RefundChanged;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * {@link PaymentEvents} on Stripe's top-up endpoint (S-16.10, S-20.1): verified with its own
 * signing secret ({@link StripeWebhooks#verify}), then the event becomes one of ours:
 *
 * <ul>
 *   <li>{@code payment_intent.succeeded} / {@code payment_intent.canceled} → {@link
 *       PaymentChanged}, with the top-up id from {@code metadata[top_up_id]};
 *   <li>{@code refund.*} with an outcome ({@code succeeded}, {@code failed}, {@code canceled}) →
 *       {@link RefundChanged}, by the refund's status rather than the event's type, since {@code
 *       refund.updated} carries every change (S-21.12);
 *   <li>a type the dispute endpoint handles → {@link MisroutedEvent};
 *   <li>everything else → {@link OtherEvent}, with the {@code pi_} a refund or dispute names.
 * </ul>
 */
@Component
@RequiredArgsConstructor
class StripePaymentEvents implements PaymentEvents {

    private final StripeProperties properties;

    @Override
    public PaymentEvent verify(String payload, @Nullable String signature) {
        Event event =
                StripeWebhooks.verify(
                        payload,
                        signature,
                        properties.webhookSecret(),
                        properties.webhookTolerance(),
                        "webhook-secret");
        StripeObject object = StripeWebhooks.object(event);
        String type = event.getType();
        return switch (type) {
            case StripeWebhooks.PAYMENT_SUCCEEDED ->
                    changed(event, Change.SUCCEEDED, (PaymentIntent) object);
            case StripeWebhooks.PAYMENT_CANCELED ->
                    changed(event, Change.CANCELED, (PaymentIntent) object);
            default -> {
                if (type.startsWith(StripeWebhooks.REFUND_EVENTS) && object instanceof Refund r) {
                    RefundChanged changed = refundChanged(event, r);
                    if (changed != null) {
                        yield changed;
                    }
                }
                if (StripeWebhooks.isDisputeType(type)) {
                    yield new MisroutedEvent(
                            event.getId(), type, StripeWebhooks.paymentIntentOf(object));
                }
                yield new OtherEvent(event.getId(), type, StripeWebhooks.paymentIntentOf(object));
            }
        };
    }

    /** Null while the refund has no outcome (pending), or names no payment. */
    private static @Nullable RefundChanged refundChanged(Event event, Refund refund) {
        RefundChange change =
                switch (String.valueOf(refund.getStatus())) {
                    case "succeeded" -> RefundChange.SUCCEEDED;
                    case "failed" -> RefundChange.FAILED;
                    case "canceled" -> RefundChange.CANCELED;
                    default -> null;
                };
        if (change == null || refund.getPaymentIntent() == null) {
            return null;
        }
        return new RefundChanged(
                event.getId(),
                event.getType(),
                change,
                refund.getId(),
                refund.getPaymentIntent(),
                refund.getFailureReason());
    }

    private static PaymentChanged changed(Event event, Change change, PaymentIntent intent) {
        return new PaymentChanged(
                event.getId(),
                event.getType(),
                change,
                intent.getId(),
                topUpId(intent),
                StripeWebhooks.money(intent.getAmount(), intent.getCurrency()),
                intent.getAmount() + " " + intent.getCurrency());
    }

    private static @Nullable UUID topUpId(PaymentIntent intent) {
        String value =
                intent.getMetadata() == null
                        ? null
                        : intent.getMetadata().get(StripePaymentGateway.TOP_UP_ID);
        if (value == null) {
            return null;
        }
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
