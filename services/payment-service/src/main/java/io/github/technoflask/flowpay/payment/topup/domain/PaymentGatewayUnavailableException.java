package io.github.technoflask.flowpay.payment.topup.domain;

/**
 * The payment provider couldn't answer now (its network, a rate limit, its own failure): the same
 * request may work later. The workflow's activities let it through, so Temporal retries; an
 * operator's request answers 503.
 */
public class PaymentGatewayUnavailableException extends RuntimeException {

    public PaymentGatewayUnavailableException(Throwable cause) {
        super(cause.getMessage(), cause);
    }
}
