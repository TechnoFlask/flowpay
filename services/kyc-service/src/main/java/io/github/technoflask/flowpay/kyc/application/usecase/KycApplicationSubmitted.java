package io.github.technoflask.flowpay.kyc.application.usecase;

import io.github.technoflask.flowpay.contracts.events.kyc.KycVerified;
import io.github.technoflask.flowpay.platform.outbox.OutboxEvent;
import java.util.UUID;

/**
 * Payload of {@code flowpay.kyc.KycApplicationSubmitted} v1 (D6). Internal to kyc-service
 * (ADR-0011): #10's verification handler consumes it. Ids only, never PII: the handler reads the
 * evidence from the database, and must re-check that the application is still {@code SUBMITTED},
 * since an event can arrive late or twice.
 */
public record KycApplicationSubmitted(UUID applicationId, UUID customerId) {

    public static final String TYPE = "flowpay.kyc.KycApplicationSubmitted";
    public static final int VERSION = 1;

    /** The topic kyc's public events share; the outbox routes {@link #AGGREGATE_TYPE} to it. */
    public static final String TOPIC = KycVerified.TOPIC;

    /** Routes to {@link #TOPIC}. */
    public static final String AGGREGATE_TYPE = "application";

    OutboxEvent toOutboxEvent() {
        return new OutboxEvent(AGGREGATE_TYPE, applicationId, TYPE, VERSION, this);
    }
}
