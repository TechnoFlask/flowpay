package io.github.technoflask.flowpay.payment.stripe.topup;

import com.stripe.StripeClient;
import com.stripe.exception.InvalidRequestException;
import com.stripe.net.RequestOptions;
import com.stripe.param.PaymentIntentCreateParams;
import com.stripe.param.PaymentIntentCreateParams.AllowedPaymentMethodType;
import com.stripe.param.PaymentIntentCreateParams.PaymentMethodOptions;
import com.stripe.param.PaymentIntentCreateParams.PaymentMethodOptions.Card;
import com.stripe.param.PaymentIntentCreateParams.PaymentMethodOptions.Card.RequestThreeDSecure;
import com.stripe.param.RefundCreateParams;
import com.stripe.param.RefundListParams;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.stripe.StripeCalls;
import io.github.technoflask.flowpay.payment.stripe.StripeProperties;
import io.github.technoflask.flowpay.payment.topup.domain.ChargeDisputedException;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGatewayRejectedException;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGatewayUnavailableException;
import java.util.List;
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
 *   <li>Cards only; 3-D Secure when the network, the issuer, a regulation or Radar asks for it
 *       ({@code request_three_d_secure=automatic}, S-26.1).
 *   <li>The amount in the currency's minor unit (paise), as Stripe takes it.
 * </ul>
 *
 * <p>Every call maps Stripe's errors the same way: a request Stripe refuses outright → {@link
 * PaymentGatewayRejectedException} (never retried); anything else → {@link
 * PaymentGatewayUnavailableException} (transient, Temporal retries).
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
                                                                RequestThreeDSecure.AUTOMATIC)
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

    /** Stripe lists newest first. */
    @Override
    public List<Refund> refunds(String paymentIntentId) {
        RefundListParams params =
                RefundListParams.builder()
                        .setPaymentIntent(paymentIntentId)
                        .setLimit(REFUNDS_LISTED)
                        .build();
        return call(() -> stripe.v1().refunds().list(params)).getData().stream()
                .map(StripePaymentGateway::refundOf)
                .toList();
    }

    /**
     * The refund that holds the charge refunded: the newest one not failed or cancelled. None would
     * mean Stripe said "already refunded" with no refund behind it: a broken invariant.
     */
    private Refund existingRefund(String paymentIntentId) {
        return refunds(paymentIntentId).stream()
                .filter(Refund::live)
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
     * Stripe's refund statuses in the workflow's words. {@code requires_action} waits for the
     * Customer, not for us, so it is pending; a card refund never needs it.
     */
    static Refund refundOf(com.stripe.model.Refund refund) {
        RefundStatus status =
                switch (refund.getStatus()) {
                    case "pending", "requires_action" -> RefundStatus.PENDING;
                    case "succeeded" -> RefundStatus.SUCCEEDED;
                    case "failed" -> RefundStatus.FAILED;
                    case "canceled" -> RefundStatus.CANCELED;
                    default ->
                            throw new PaymentGatewayRejectedException(
                                    "Refund "
                                            + refund.getId()
                                            + " has an unknown status "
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

    private <T> T call(StripeCalls.StripeCall<T> request) {
        try {
            return StripeCalls.call(properties, request, PaymentGatewayRejectedException::new);
        } catch (StripeCalls.StripeUnavailableException e) {
            throw new PaymentGatewayUnavailableException(e);
        }
    }
}
