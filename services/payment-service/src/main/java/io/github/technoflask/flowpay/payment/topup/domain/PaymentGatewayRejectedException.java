package io.github.technoflask.flowpay.payment.topup.domain;

import org.jspecify.annotations.Nullable;

/**
 * The payment provider refused the request itself (an invalid parameter, a bad API key): retrying
 * the same request would fail the same way.
 */
public class PaymentGatewayRejectedException extends RuntimeException {

    public PaymentGatewayRejectedException(@Nullable String message, @Nullable Throwable cause) {
        super(message, cause);
    }
}
