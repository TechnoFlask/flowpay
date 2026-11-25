package io.github.technoflask.flowpay.payment.topup.workflow;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.topup.domain.ChargeDisputedException;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.PaymentIntent;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.PaymentStatus;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.Refund;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGatewayRejectedException;
import io.temporal.failure.ApplicationFailure;
import io.temporal.spring.boot.ActivityImpl;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Calls the {@link PaymentGateway}. A request the provider refuses outright fails non-retryable; a
 * network error, a timeout or a provider 5xx propagates and Temporal retries it. Retrying is safe:
 * creating is idempotent on the top-up id, cancelling twice ends in the same status, a refund is
 * idempotent on its key and on the money (S-21.4), and reading changes nothing.
 */
@Component
@ActivityImpl(taskQueues = TopUpWorkflow.TASK_QUEUE)
@RequiredArgsConstructor
@Slf4j
public class PaymentActivitiesImpl implements PaymentActivities {

    static final String PAYMENT_GATEWAY_REJECTED = "PaymentGatewayRejected";

    /** The refund wasn't made: the Customer disputed the charge (S-21.5). */
    static final String CHARGE_DISPUTED = "ChargeDisputed";

    private final PaymentGateway gateway;

    @Override
    public PaymentIntent createPaymentIntent(UUID topUpId, String amount, String currency) {
        return guarded(
                "create the PaymentIntent for Top-up " + topUpId,
                () ->
                        gateway.createPaymentIntent(
                                topUpId, Money.parse(amount, Currency.valueOf(currency))));
    }

    @Override
    public PaymentStatus cancelPaymentIntent(String paymentIntentId) {
        return guarded(
                "cancel " + paymentIntentId, () -> gateway.cancelPaymentIntent(paymentIntentId));
    }

    @Override
    public PaymentStatus paymentStatus(String paymentIntentId) {
        return guarded("read " + paymentIntentId, () -> gateway.paymentStatus(paymentIntentId));
    }

    @Override
    public Refund refund(UUID topUpId, String paymentIntentId) {
        try {
            return guarded(
                    "refund " + paymentIntentId, () -> gateway.refund(topUpId, paymentIntentId));
        } catch (ChargeDisputedException e) {
            log.warn("No refund for Top-up {}: {}", topUpId, e.getMessage());
            throw ApplicationFailure.newNonRetryableFailureWithCause(
                    e.getMessage(), CHARGE_DISPUTED, e);
        }
    }

    @Override
    public Refund refundStatus(String refundId) {
        return guarded("read " + refundId, () -> gateway.refundStatus(refundId));
    }

    private static <T> T guarded(String what, Supplier<T> call) {
        try {
            return call.get();
        } catch (PaymentGatewayRejectedException e) {
            log.warn("The provider refused to {}: {}", what, e.getMessage());
            throw ApplicationFailure.newNonRetryableFailureWithCause(
                    e.getMessage(), PAYMENT_GATEWAY_REJECTED, e);
        }
    }
}
