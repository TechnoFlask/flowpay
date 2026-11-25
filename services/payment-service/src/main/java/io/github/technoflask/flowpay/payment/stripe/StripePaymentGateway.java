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
 */
@Component
@RequiredArgsConstructor
class StripePaymentGateway implements PaymentGateway {

    static final String TOP_UP_ID = "top_up_id";

    private final StripeClient stripe;
    private final StripeProperties properties;

    @Override
    public PaymentIntent createPaymentIntent(UUID topUpId, Money amount) {
        if (!properties.isConfigured()) {
            throw new PaymentGatewayRejectedException(
                    "Stripe is not configured (flowpay.stripe.secret-key)", null);
        }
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
        try {
            com.stripe.model.PaymentIntent created =
                    stripe.v1().paymentIntents().create(params, options);
            return new PaymentIntent(created.getId(), created.getClientSecret());
        } catch (InvalidRequestException | AuthenticationException | IdempotencyException e) {
            // Stripe refused the request itself (AuthenticationException covers a bad key and
            // PermissionException); the same request would be refused again.
            throw new PaymentGatewayRejectedException(e.getMessage(), e);
        } catch (StripeException e) {
            // Network, rate limit, Stripe's own 5xx: transient, retried by Temporal.
            throw new StripeUnavailableException(e);
        }
    }

    /** 500.00 INR is 50000 paise. Exact: Money already has the currency's scale. */
    static long minorUnits(Money amount) {
        return amount.amount().movePointRight(amount.currency().scale()).longValueExact();
    }

    /** A transient Stripe failure, unchecked so the activity propagates it for a retry. */
    static final class StripeUnavailableException extends RuntimeException {

        StripeUnavailableException(StripeException cause) {
            super("Stripe is unavailable: " + cause.getMessage(), cause);
        }
    }
}
