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
import io.github.technoflask.flowpay.payment.topup.domain.PaymentEvents.InvalidSignatureException;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentEvents.NotConfiguredException;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Locale;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * What both webhook endpoints share: verifying an event, reading its object, and which event types
 * each endpoint takes. Stripe signs each endpoint with its own secret and sends it only the types
 * ticked for it in the dashboard; a type ticked on the wrong endpoint is told apart from one we
 * never handle, so it can alert instead of being ignored.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class StripeWebhooks {

    public static final String PAYMENT_SUCCEEDED = "payment_intent.succeeded";
    public static final String PAYMENT_CANCELED = "payment_intent.canceled";
    public static final String REFUND_EVENTS = "refund.";
    static final String DISPUTE_CREATED = "charge.dispute.created";
    static final String DISPUTE_CLOSED = "charge.dispute.closed";

    /** The types the top-up endpoint handles: payments and refunds. */
    public static boolean isTopUpType(String type) {
        return type.equals(PAYMENT_SUCCEEDED)
                || type.equals(PAYMENT_CANCELED)
                || type.startsWith(REFUND_EVENTS);
    }

    /** The types the dispute endpoint handles. Other {@code charge.dispute.*} are ignored. */
    public static boolean isDisputeType(String type) {
        return type.equals(DISPUTE_CREATED) || type.equals(DISPUTE_CLOSED);
    }

    /**
     * {@code Webhook.constructEvent} checks the HMAC over the raw body with the endpoint's secret
     * and refuses a timestamp older than the tolerance (a replay).
     *
     * @param setting the property that holds {@code secret}, for the not-configured message
     */
    public static Event verify(
            String payload,
            @Nullable String signature,
            String secret,
            Duration tolerance,
            String setting) {
        if (secret.isBlank()) {
            throw new NotConfiguredException(
                    "Stripe webhooks are not configured (flowpay.stripe." + setting + ")");
        }
        if (signature == null) {
            throw new InvalidSignatureException("No Stripe-Signature header", null);
        }
        try {
            return Webhook.constructEvent(payload, signature, secret, tolerance.toSeconds());
        } catch (SignatureVerificationException e) {
            throw new InvalidSignatureException("Stripe signature refused: " + e.getMessage(), e);
        }
    }

    /**
     * The event's object. The SDK only deserializes it safely when the event's API version is the
     * one it was built for; events from {@code stripe listen} use the account's version, so fall
     * back to the lenient read. The fields we use (ids, amounts, currency, statuses, metadata) are
     * stable.
     */
    public static StripeObject object(Event event) {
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

    /** Stripe's minor units back to Money; null for a currency FlowPay doesn't hold. */
    public static @Nullable Money money(@Nullable Long minorUnits, @Nullable String currency) {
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

    /** The {@code pi_} an event's object names, if it names one. */
    public static @Nullable String paymentIntentOf(StripeObject object) {
        return switch (object) {
            case Refund refund -> refund.getPaymentIntent();
            case Dispute dispute -> dispute.getPaymentIntent();
            case PaymentIntent intent -> intent.getId();
            default -> null;
        };
    }
}
