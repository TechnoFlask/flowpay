package io.github.technoflask.flowpay.kyc.application.usecase;

import io.github.technoflask.flowpay.platform.outbox.OutboxEvent;
import java.time.Instant;
import java.util.UUID;

/**
 * Payload of {@code flowpay.kyc.KycReviewRequired} v1: the Customer's rejections reached the cap.
 * Internal (ADR-0011), with no consumer yet: the hook for the admin review flow. Review Required is
 * derived, not stored, so this event is the only record of the moment; it commits with the
 * rejection. Facts and ids only (decided in #10): the consumer is kyc-service, which reads the
 * history from its database, and other services' consumers see the bytes on the shared topic.
 *
 * @param applicationId the application whose rejection reached the cap
 */
public record KycReviewRequired(
        UUID customerId, UUID applicationId, int rejectionCount, Instant reachedAt) {

    public static final String TYPE = "flowpay.kyc.KycReviewRequired";
    public static final int VERSION = 1;

    OutboxEvent toOutboxEvent() {
        return new OutboxEvent(
                KycApplicationSubmitted.AGGREGATE_TYPE, applicationId, TYPE, VERSION, this);
    }
}
