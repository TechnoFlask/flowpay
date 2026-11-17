package io.github.technoflask.flowpay.platform.events;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * An event read from Kafka, as handed to an {@link EventHandler}.
 *
 * @param id the CloudEvents {@code ce_id}: the outbox row's ID, unique per event
 * @param type the CloudEvents {@code ce_type}, such as {@code flowpay.kyc.KycVerified}
 * @param version the payload version, {@code ce_eventversion}
 * @param subject the CloudEvents {@code ce_subject}: the aggregate's ID, also the record key
 * @param time the CloudEvents {@code ce_time}: when the event occurred, the outbox row's {@code
 *     occurred_at}. The relay always sets it; {@code null} only for a record published without it.
 *     A handler that needs it throws {@link NonRetryableEventException} when it is missing.
 * @param payload the deserialized and validated payload
 */
public record ConsumedEvent<T>(
        UUID id,
        String type,
        int version,
        String subject,
        @Nullable OffsetDateTime time,
        T payload) {}
