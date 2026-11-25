package io.github.technoflask.flowpay.payment.stripe;

import com.stripe.exception.EventDataObjectDeserializationException;
import com.stripe.exception.SignatureVerificationException;
import com.stripe.model.Dispute;
import com.stripe.model.Event;
import com.stripe.model.EventDataObjectDeserializer;
import com.stripe.model.PaymentIntent;
import com.stripe.model.Refund;
import com.stripe.model.StripeObject;
import com.stripe.net.Webhook;
import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentEvents;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentEvents.RefundChange;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentEvents.RefundChanged;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * {@link PaymentEvents} on Stripe's webhooks (S-16.10, S-20.1): {@code Webhook.constructEvent}
 * checks the HMAC over the raw body with our endpoint secret and refuses a timestamp older than the
 * tolerance (a replay), then the event becomes one of ours:
 *
 * <ul>
 *   <li>{@code payment_intent.succeeded} / {@code payment_intent.canceled} → {@link
 *       PaymentChanged}, with the top-up id from {@code metadata[top_up_id]};
 *   <li>{@code refund.*} with an outcome ({@code succeeded}, {@code failed}, {@code canceled}) →
 *       {@link RefundChanged}, by the refund's status rather than the event's type, since {@code
 *       refund.updated} carries every change (S-21.12);
 *   <li>everything else → {@link OtherEvent}, with the {@code pi_} a refund or dispute names.
 * </ul>
 */
@Component
@RequiredArgsConstructor
class StripePaymentEvents implements PaymentEvents {

    static final String SUCCEEDED = "payment_intent.succeeded";
    static final String CANCELED = "payment_intent.canceled";
    static final String REFUND_EVENTS = "refund.";

    private final StripeProperties properties;

    @Override
    public PaymentEvent verify(String payload, @Nullable String signature) {
        if (!properties.isWebhookConfigured()) {
            throw new NotConfiguredException(
                    "Stripe webhooks are not configured (flowpay.stripe.webhook-secret)");
        }
        if (signature == null) {
            throw new InvalidSignatureException("No Stripe-Signature header", null);
        }
        Event event;
        try {
            event =
                    Webhook.constructEvent(
                            payload,
                            signature,
                            properties.webhookSecret(),
                            properties.webhookTolerance().toSeconds());
        } catch (SignatureVerificationException e) {
            throw new InvalidSignatureException("Stripe signature refused: " + e.getMessage(), e);
        }
        StripeObject object = object(event);
        return switch (event.getType()) {
            case SUCCEEDED -> changed(event, Change.SUCCEEDED, (PaymentIntent) object);
            case CANCELED -> changed(event, Change.CANCELED, (PaymentIntent) object);
            default -> {
                if (event.getType().startsWith(REFUND_EVENTS) && object instanceof Refund refund) {
                    RefundChanged changed = refundChanged(event, refund);
                    if (changed != null) {
                        yield changed;
                    }
                }
                yield new OtherEvent(event.getId(), event.getType(), paymentIntentOf(object));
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
                money(intent.getAmount(), intent.getCurrency()),
                intent.getAmount() + " " + intent.getCurrency());
    }

    /**
     * The event's object. The SDK only deserializes it safely when the event's API version is the
     * one it was built for; events from {@code stripe listen} use the account's version, so fall
     * back to the lenient read. The fields we use (ids, amount, currency, metadata) are stable.
     */
    private static StripeObject object(Event event) {
        EventDataObjectDeserializer data = event.getDataObjectDeserializer();
        if (data.getObject().isPresent()) {
            return data.getObject().get();
        }
        try {
            return data.deserializeUnsafe();
        } catch (EventDataObjectDeserializationException e) {
            throw new IllegalStateException("Unreadable Stripe event " + event.getId(), e);
        }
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

    /** Stripe's minor units back to Money; null for a currency FlowPay doesn't hold. */
    static @Nullable Money money(@Nullable Long minorUnits, @Nullable String currency) {
        if (minorUnits == null || currency == null) {
            return null;
        }
        Currency ours;
        try {
            ours = Currency.valueOf(currency.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
        return new Money(BigDecimal.valueOf(minorUnits, ours.scale()), ours);
    }

    private static @Nullable String paymentIntentOf(StripeObject object) {
        return switch (object) {
            case Refund refund -> refund.getPaymentIntent();
            case Dispute dispute -> dispute.getPaymentIntent();
            case PaymentIntent intent -> intent.getId();
            default -> null;
        };
    }
}
