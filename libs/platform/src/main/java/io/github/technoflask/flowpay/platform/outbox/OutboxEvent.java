package io.github.technoflask.flowpay.platform.outbox;

import java.util.Objects;
import java.util.UUID;

/**
 * An event to publish through the outbox (ADR-0002).
 *
 * @param aggregateType the aggregate type, which names the topic: {@code flowpay.<context>.<type>}
 * @param aggregateId the aggregate's ID; the Kafka key, so one aggregate's events stay in order
 * @param type the CloudEvents {@code ce_type}, such as {@code flowpay.kyc.KycVerified}
 * @param version the payload version, published as {@code ce_eventversion}; starts at 1
 * @param payload the payload record, serialized as JSON. Public payloads live in {@code
 *     libs/contracts}, internal ones in the producing service (ADR-0011). Never PII.
 */
public record OutboxEvent(
        String aggregateType, UUID aggregateId, String type, int version, Object payload) {

    public OutboxEvent {
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(payload, "payload");
        if (version < 1) {
            throw new IllegalArgumentException("version must be at least 1, was " + version);
        }
    }
}
