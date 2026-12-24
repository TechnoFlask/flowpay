package io.github.technoflask.flowpay.platform.events;

import static java.nio.charset.StandardCharsets.UTF_8;

import io.github.technoflask.flowpay.platform.Alerts;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.listener.ConsumerAwareRecordRecoverer;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.kafka.support.KafkaUtils;

/**
 * Alerts on every dead letter: the event's effect is missing until someone fixes the cause and
 * re-drives it, and the DLT keeps it only for its retention.
 *
 * <p>It alerts once the record is on the DLT. If publishing it fails, nothing is set aside: the
 * record is delivered again.
 *
 * <p>The failure is named by its type only, since a message may hold payload values. The dead
 * letter's {@code kafka_dlt-*} headers have the rest.
 */
@Slf4j
@RequiredArgsConstructor
final class DeadLetterAlerts implements ConsumerAwareRecordRecoverer {

    private final ConsumerAwareRecordRecoverer deadLetters;

    @Override
    public void accept(
            ConsumerRecord<?, ?> record,
            @Nullable Consumer<?, ?> consumer,
            @Nullable Exception failure) {
        deadLetters.accept(record, consumer, failure);
        log.error(
                Alerts.ALERT,
                "Event {} ({}) for {} was not handled by {}: {}. It is on {}{}, from partition {}"
                        + " offset {}; fix the cause, then re-drive it",
                header(record, "ce_id"),
                header(record, "ce_type"),
                record.key(),
                KafkaUtils.getConsumerGroupId(),
                typeOf(failure),
                record.topic(),
                EventConsumerAutoConfiguration.DLT_SUFFIX,
                record.partition(),
                record.offset());
    }

    /** What the listener threw, without Spring Kafka's wrapper. */
    private static String typeOf(@Nullable Exception failure) {
        if (failure == null) {
            return "unknown failure";
        }
        Throwable cause = failure.getCause();
        return failure instanceof ListenerExecutionFailedException && cause != null
                ? cause.getClass().getName()
                : failure.getClass().getName();
    }

    /** A record may be here because the header is missing. */
    private static String header(ConsumerRecord<?, ?> record, String name) {
        Header header = record.headers().lastHeader(name);
        return header == null || header.value() == null
                ? "without " + name
                : new String(header.value(), UTF_8);
    }
}
