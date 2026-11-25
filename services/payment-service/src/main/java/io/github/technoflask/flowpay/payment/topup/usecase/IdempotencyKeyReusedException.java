package io.github.technoflask.flowpay.payment.topup.usecase;

import java.util.UUID;

/** A repeated {@code Idempotency-Key} with a different amount than the Top-up it made. */
public class IdempotencyKeyReusedException extends RuntimeException {

    public IdempotencyKeyReusedException(UUID topUpId) {
        super("The Idempotency-Key already started Top-up " + topUpId + " for another amount");
    }
}
