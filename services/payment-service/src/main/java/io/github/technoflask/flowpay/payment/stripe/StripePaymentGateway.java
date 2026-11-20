package io.github.technoflask.flowpay.payment.stripe;

import com.stripe.StripeClient;
import com.stripe.exception.AuthenticationException;
import com.stripe.exception.IdempotencyException;
import com.stripe.exception.InvalidRequestException;
import com.stripe.exception.StripeException;
import com.stripe.net.RequestOptions;
import com.stripe.param.PaymentIntentCreateParams;
import com.stripe.param.PaymentIntentCreateParams.AllowedPaymentMethodType;
import com.stripe.param.PaymentIntentCreateParams.PaymentMethodOptions;
import com.stripe.param.PaymentIntentCreateParams.PaymentMethodOptions.Card;
import com.stripe.param.PaymentIntentCreateParams.PaymentMethodOptions.Card.RequestThreeDSecure;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGatewayRejectedException;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * {@link PaymentGateway} on Stripe (S-16.4, S-19.9). The PaymentIntent is created here, server
 * side, so the amount is ours; the browser only confirms it with the {@code client_secret}.
 *
 * <ul>
 *   <li>{@code Idempotency-Key}: the top-up id, so a retried activity gets the same PaymentIntent.
 *   <li>{@code metadata[top_up_id]}: routes Stripe's PaymentIntent events to the workflow
 *       (S-16.12).
 *   <li>Cards only, 3-D Secure on every payment ({@code request_three_d_secure=any}, S-16.15).
 *   <li>The amount in the currency's minor unit (paise), as Stripe takes it.
 * </ul>
 *
 * <p>Every call maps Stripe's errors the same way: a request Stripe refuses outright → {@link
 * PaymentGatewayRejectedException} (never retried); anything else → {@link
 * StripeUnavailableException} (transient, Temporal retries).
 */
@Component
@RequiredArgsConstructor
class StripePaymentGateway implements PaymentGateway {

    static final String TOP_UP_ID = "top_up_id";

    /** Stripe's error code for "this PaymentIntent's status doesn't allow that". */
    static final String UNEXPECTED_STATE = "payment_intent_unexpected_state";

    private final StripeClient stripe;
    private final StripeProperties properties;

    @Override
    public PaymentIntent createPaymentIntent(UUID topUpId, Money amount) {
        PaymentIntentCreateParams params =
                PaymentIntentCreateParams.builder()
                        .setAmount(minorUnits(amount))
                        .setCurrency(amount.currency().name().toLowerCase(Locale.ROOT))
                        .addAllowedPaymentMethodType(AllowedPaymentMethodType.CARD)
                        .setPaymentMethodOptions(
                                PaymentMethodOptions.builder()
                                        .setCard(
                                                Card.builder()
                                                        .setRequestThreeDSecure(
                                                                RequestThreeDSecure.ANY)
                                                        .build())
                                        .build())
                        .putMetadata(TOP_UP_ID, topUpId.toString())
                        .build();
        RequestOptions options =
                RequestOptions.builder().setIdempotencyKey(topUpId.toString()).build();
        com.stripe.model.PaymentIntent created =
                call(() -> stripe.v1().paymentIntents().create(params, options));
        return new PaymentIntent(created.getId(), created.getClientSecret());
    }

    /**
     * Stripe answers a cancel synchronously (S-18.10). When the PaymentIntent's status doesn't
     * allow it (it succeeded, is processing, or is already cancelled), Stripe refuses with {@value
     * UNEXPECTED_STATE}; that refusal is an answer, not an error, so we read the status it refers
     * to. Cancel needs no idempotency key: cancelling twice ends in the same status.
     */
    @Override
    public PaymentStatus cancelPaymentIntent(String paymentIntentId) {
        try {
            return status(call(() -> stripe.v1().paymentIntents().cancel(paymentIntentId)));
        } catch (PaymentGatewayRejectedException e) {
            if (e.getCause() instanceof InvalidRequestException invalid
                    && UNEXPECTED_STATE.equals(invalid.getCode())) {
                return paymentStatus(paymentIntentId);
            }
            throw e;
        }
    }

    @Override
    public PaymentStatus paymentStatus(String paymentIntentId) {
        return status(call(() -> stripe.v1().paymentIntents().retrieve(paymentIntentId)));
    }

    /**
     * Stripe's statuses in the workflow's words. {@code requires_capture} would mean a manual
     * capture we never ask for, so it is a broken invariant, not a status to wait on.
     */
    static PaymentStatus status(com.stripe.model.PaymentIntent intent) {
        return switch (intent.getStatus()) {
            case "requires_payment_method", "requires_confirmation", "requires_action" ->
                    PaymentStatus.AWAITING_CUSTOMER;
            case "processing" -> PaymentStatus.PROCESSING;
            case "succeeded" -> PaymentStatus.SUCCEEDED;
            case "canceled" -> PaymentStatus.CANCELED;
            default ->
                    throw new PaymentGatewayRejectedException(
                            "PaymentIntent "
                                    + intent.getId()
                                    + " has a status we never ask for: "
                                    + intent.getStatus(),
                            null);
        };
    }

    /** 500.00 INR is 50000 paise. Exact: Money already has the currency's scale. */
    static long minorUnits(Money amount) {
        return amount.amount().movePointRight(amount.currency().scale()).longValueExact();
    }

    private <T> T call(StripeCall<T> request) {
        if (!properties.isConfigured()) {
            throw new PaymentGatewayRejectedException(
                    "Stripe is not configured (flowpay.stripe.secret-key)", null);
        }
        try {
            return request.send();
        } catch (InvalidRequestException | AuthenticationException | IdempotencyException e) {
            // Stripe refused the request itself (AuthenticationException covers a bad key and
            // PermissionException); the same request would be refused again.
            throw new PaymentGatewayRejectedException(e.getMessage(), e);
        } catch (StripeException e) {
            // Network, rate limit, Stripe's own 5xx: transient, retried by Temporal.
            throw new StripeUnavailableException(e);
        }
    }

    @FunctionalInterface
    private interface StripeCall<T> {
        T send() throws StripeException;
    }

    /** A transient Stripe failure, unchecked so the activity propagates it for a retry. */
    static final class StripeUnavailableException extends RuntimeException {

        StripeUnavailableException(StripeException cause) {
            super("Stripe is unavailable: " + cause.getMessage(), cause);
        }
    }
}
