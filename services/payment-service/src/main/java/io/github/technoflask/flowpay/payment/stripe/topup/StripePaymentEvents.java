package io.github.technoflask.flowpay.payment.stripe.topup;

import com.stripe.model.Event;
import com.stripe.model.PaymentIntent;
import com.stripe.model.Refund;
import com.stripe.model.StripeObject;
import io.github.technoflask.flowpay.payment.stripe.StripeProperties;
import io.github.technoflask.flowpay.payment.stripe.StripeWebhooks;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentEvents;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * {@link PaymentEvents} on Stripe's top-up endpoint: verified with its own signing secret ({@link
 * StripeWebhooks#verify}), then the event becomes one of ours:
 *
 * <ul>
 *   <li>{@code payment_intent.succeeded} / {@code payment_intent.canceled} → {@link
 *       PaymentChanged}, with the top-up id from {@code metadata[top_up_id]};
 *   <li>{@code refund.*} with an outcome ({@code succeeded}, {@code failed}, {@code canceled}) →
 *       {@link RefundChanged}, by the refund's status rather than the event's type, since {@code
 *       refund.updated} carries every change;
 *   <li>one of those types carrying some other object → {@link UnreadableEvent};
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
        if (type.equals(StripeWebhooks.PAYMENT_SUCCEEDED)) {
            return paymentChanged(event, Change.SUCCEEDED, object);
        }
        if (type.equals(StripeWebhooks.PAYMENT_CANCELED)) {
            return paymentChanged(event, Change.CANCELED, object);
        }
        if (type.startsWith(StripeWebhooks.REFUND_EVENTS)) {
            return object instanceof Refund refund
                    ? refundChanged(event, refund)
                    : new UnreadableEvent(event.getId(), type);
        }
        if (StripeWebhooks.isDisputeType(type)) {
            return new MisroutedEvent(event.getId(), type, StripeWebhooks.paymentIntentOf(object));
        }
        return new OtherEvent(event.getId(), type, StripeWebhooks.paymentIntentOf(object));
    }

    private static PaymentEvent paymentChanged(Event event, Change change, StripeObject object) {
        if (!(object instanceof PaymentIntent intent)) {
            return new UnreadableEvent(event.getId(), event.getType());
        }
        return new PaymentChanged(
                event.getId(),
                event.getType(),
                change,
                intent.getId(),
                topUpId(intent),
                StripeWebhooks.money(intent.getAmount(), intent.getCurrency()),
                intent.getAmount() + " " + intent.getCurrency());
    }

    /** {@link OtherEvent} while the refund has no outcome (pending), or names no payment. */
    private static PaymentEvent refundChanged(Event event, Refund refund) {
        RefundChange change =
                switch (String.valueOf(refund.getStatus())) {
                    case "succeeded" -> RefundChange.SUCCEEDED;
                    case "failed" -> RefundChange.FAILED;
                    case "canceled" -> RefundChange.CANCELED;
                    default -> null;
                };
        if (change == null || refund.getPaymentIntent() == null) {
            return new OtherEvent(event.getId(), event.getType(), refund.getPaymentIntent());
        }
        return new RefundChanged(
                event.getId(),
                event.getType(),
                change,
                refund.getId(),
                refund.getPaymentIntent(),
                refund.getFailureReason());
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
