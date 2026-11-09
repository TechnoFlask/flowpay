package io.github.technoflask.flowpay.kyc.application.usecase;

import io.github.technoflask.flowpay.platform.outbox.OutboxEvent;
import java.time.Instant;
import java.util.UUID;

/**
 * Payload of {@code flowpay.kyc.KycRejected} v1. Public (ADR-0011): notification-service tells the
 * Customer. No Rejection Reason (decided in #10): the topic is read by other services, {@code
 * DUPLICATE_PAN} must never leave kyc-service, and {@code GET /v1/kyc/applications/current} already
 * shows the Customer what they may see.
 */
public record KycRejected(UUID customerId, Instant rejectedAt) {

    public static final String TYPE = "flowpay.kyc.KycRejected";
    public static final int VERSION = 1;

    OutboxEvent toOutboxEvent(UUID applicationId) {
        return new OutboxEvent(
                KycApplicationSubmitted.AGGREGATE_TYPE, applicationId, TYPE, VERSION, this);
    }
}
