package io.github.technoflask.flowpay.payment.topup.usecase;

import java.util.UUID;

/** A workflow asked to move a Top-up that has no row: misrouting or data loss, never business. */
public class TopUpNotFoundException extends RuntimeException {

    public TopUpNotFoundException(UUID id) {
        super("No Top-up " + id);
    }
}
