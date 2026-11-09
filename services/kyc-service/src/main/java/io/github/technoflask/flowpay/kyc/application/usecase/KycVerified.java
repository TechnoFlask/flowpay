package io.github.technoflask.flowpay.kyc.application.usecase;

import io.github.technoflask.flowpay.platform.outbox.OutboxEvent;
import java.time.Instant;
import java.util.UUID;

/**
 * Payload of {@code flowpay.kyc.KycVerified} v1. Public (ADR-0011): wallet-service provisions the
 * Wallet from it (ADR-0003) and notification-service tells the Customer. No PII (decided in #10,
 * replacing the issue's displayName and phone); the application id is the record key and {@code
 * ce_subject}.
 */
public record KycVerified(UUID customerId, Instant verifiedAt) {

    public static final String TYPE = "flowpay.kyc.KycVerified";
    public static final int VERSION = 1;

    OutboxEvent toOutboxEvent(UUID applicationId) {
        return new OutboxEvent(
                KycApplicationSubmitted.AGGREGATE_TYPE, applicationId, TYPE, VERSION, this);
    }
}
