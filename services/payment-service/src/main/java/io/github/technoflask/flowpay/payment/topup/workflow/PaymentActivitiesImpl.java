package io.github.technoflask.flowpay.payment.topup.workflow;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.PaymentIntent;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGatewayRejectedException;
import io.temporal.failure.ApplicationFailure;
import io.temporal.spring.boot.ActivityImpl;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Calls the {@link PaymentGateway}. A request the provider refuses outright fails non-retryable; a
 * network error, a timeout or a provider 5xx propagates and Temporal retries it, which is safe
 * because the call is idempotent on the top-up id.
 */
@Component
@ActivityImpl(taskQueues = TopUpWorkflow.TASK_QUEUE)
@RequiredArgsConstructor
@Slf4j
public class PaymentActivitiesImpl implements PaymentActivities {

    static final String PAYMENT_GATEWAY_REJECTED = "PaymentGatewayRejected";

    private final PaymentGateway gateway;

    @Override
    public PaymentIntent createPaymentIntent(UUID topUpId, String amount, String currency) {
        try {
            return gateway.createPaymentIntent(
                    topUpId, Money.parse(amount, Currency.valueOf(currency)));
        } catch (PaymentGatewayRejectedException e) {
            log.warn(
                    "PaymentIntent for Top-up {} refused by the provider: {}",
                    topUpId,
                    e.getMessage());
            throw ApplicationFailure.newNonRetryableFailureWithCause(
                    e.getMessage(), PAYMENT_GATEWAY_REJECTED, e);
        }
    }
}
