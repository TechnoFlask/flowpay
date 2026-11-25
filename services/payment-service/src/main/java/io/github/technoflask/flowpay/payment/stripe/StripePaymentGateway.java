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
import com.stripe.param.RefundCreateParams;
import com.stripe.param.RefundListParams;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.topup.domain.ChargeDisputedException;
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

    static final String REFUND_KEY_PREFIX = "refund-";

    /** Stripe's error code for refunding a charge that is already fully refunded. */
    static final String CHARGE_ALREADY_REFUNDED = "charge_already_refunded";

    /** Stripe's error code for refunding a charge the Customer has disputed. */
    static final String CHARGE_DISPUTED = "charge_disputed";

    /** Enough to find the live one among a payment's refunds: we make one, a human maybe one. */
    private static final long REFUNDS_LISTED = 10;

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
     * A full refund of the PaymentIntent (S-21.4), with {@code Idempotency-Key} {@value
     * #REFUND_KEY_PREFIX}{@code <topUpId>}: the PaymentIntent already uses the bare top-up id, and
     * Stripe's keys are account-wide, so reusing it on another endpoint would be an idempotency
     * error. Two refusals are answers, not errors:
     *
     * <ul>
     *   <li>{@value #CHARGE_ALREADY_REFUNDED}: a refund exists already (a human's, or ours after
     *       Stripe forgot the key at 24 h); answer with it, for the workflow to adopt;
     *   <li>{@value #CHARGE_DISPUTED}: the Customer disputed the charge; no refund is made.
     * </ul>
     */
    @Override
    public Refund refund(UUID topUpId, String paymentIntentId) {
        RefundCreateParams params =
                RefundCreateParams.builder().setPaymentIntent(paymentIntentId).build();
        RequestOptions options =
                RequestOptions.builder().setIdempotencyKey(REFUND_KEY_PREFIX + topUpId).build();
        try {
            return refundOf(call(() -> stripe.v1().refunds().create(params, options)));
        } catch (PaymentGatewayRejectedException e) {
            String code =
                    e.getCause() instanceof InvalidRequestException invalid
                            ? invalid.getCode()
                            : null;
            if (CHARGE_ALREADY_REFUNDED.equals(code)) {
                return existingRefund(paymentIntentId);
            }
            if (CHARGE_DISPUTED.equals(code)) {
                throw new ChargeDisputedException(paymentIntentId, e);
            }
            throw e;
        }
    }

    @Override
    public Refund refundStatus(String refundId) {
        return refundOf(call(() -> stripe.v1().refunds().retrieve(refundId)));
    }

    /**
     * The refund that holds the charge refunded: the newest one not failed or cancelled (Stripe
     * lists newest first). None would mean Stripe said "already refunded" with no refund behind it:
     * a broken invariant.
     */
    private Refund existingRefund(String paymentIntentId) {
        RefundListParams params =
                RefundListParams.builder()
                        .setPaymentIntent(paymentIntentId)
                        .setLimit(REFUNDS_LISTED)
                        .build();
        return call(() -> stripe.v1().refunds().list(params)).getData().stream()
                .map(StripePaymentGateway::refundOf)
                .filter(
                        refund ->
                                refund.status() == RefundStatus.PENDING
                                        || refund.status() == RefundStatus.SUCCEEDED)
                .findFirst()
                .orElseThrow(
                        () ->
                                new PaymentGatewayRejectedException(
                                        "Stripe says "
                                                + paymentIntentId
                                                + " is refunded, but lists no live refund",
                                        null));
    }

    /**
     * Stripe's refund statuses in the workflow's words. {@code requires_action} is for payment
     * methods without native refunds, never cards, so it is a broken invariant.
     */
    static Refund refundOf(com.stripe.model.Refund refund) {
        RefundStatus status =
                switch (refund.getStatus()) {
                    case "pending" -> RefundStatus.PENDING;
                    case "succeeded" -> RefundStatus.SUCCEEDED;
                    case "failed" -> RefundStatus.FAILED;
                    case "canceled" -> RefundStatus.CANCELED;
                    default ->
                            throw new PaymentGatewayRejectedException(
                                    "Refund "
                                            + refund.getId()
                                            + " has a status a card refund never has: "
                                            + refund.getStatus(),
                                    null);
                };
        return new Refund(refund.getId(), status, refund.getFailureReason());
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
