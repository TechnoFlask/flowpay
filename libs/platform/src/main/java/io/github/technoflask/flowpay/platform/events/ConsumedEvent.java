package io.github.technoflask.flowpay.platform.events;

import java.util.UUID;

/**
 * An event read from Kafka, as handed to an {@link EventHandler}.
 *
 * @param id the CloudEvents {@code ce_id}: the outbox row's ID, unique per event
 * @param type the CloudEvents {@code ce_type}, such as {@code flowpay.kyc.KycVerified}
 * @param version the payload version, {@code ce_eventversion}
 * @param subject the CloudEvents {@code ce_subject}: the aggregate's ID, also the record key
 * @param payload the deserialized and validated payload
 */
public record ConsumedEvent<T>(UUID id, String type, int version, String subject, T payload) {}
