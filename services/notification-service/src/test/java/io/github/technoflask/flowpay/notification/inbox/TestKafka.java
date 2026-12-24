package io.github.technoflask.flowpay.notification.inbox;

import static java.nio.charset.StandardCharsets.UTF_8;

import io.github.technoflask.flowpay.platform.testing.ServiceKafka;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.function.Supplier;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.util.function.SingletonSupplier;

/** Sends the {@link Events} a test builds, with a plain producer, and reads the DLTs. */
public final class TestKafka {

    private static final Supplier<KafkaProducer<String, String>> PRODUCER =
            SingletonSupplier.of(
                    () ->
                            new KafkaProducer<>(
                                    Map.of(
                                            ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,
                                            ServiceKafka.bootstrapServers()),
                                    new StringSerializer(),
                                    new StringSerializer()));

    private TestKafka() {}

    /**
     * Sends the event and waits for the broker to have it.
     *
     * @return the event's id
     */
    public static UUID send(ProducerRecord<String, String> record) {
        try {
            PRODUCER.get().send(record).get();
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        return UUID.fromString(header(record.headers().lastHeader("ce_id")));
    }

    /** Whether the event is on the topic's dead-letter topic. */
    public static boolean deadLettered(String topic, UUID event) {
        return deadLetter(topic, event).isPresent();
    }

    /** The class name of the exception that sent the event to the topic's dead-letter topic. */
    public static Optional<String> deadLetterCause(String topic, UUID event) {
        return deadLetter(topic, event)
                .map(
                        record ->
                                header(
                                        record.headers()
                                                .lastHeader(
                                                        KafkaHeaders.DLT_EXCEPTION_CAUSE_FQCN)));
    }

    /** Reads all of the dead-letter topic for the event. */
    private static Optional<ConsumerRecord<String, String>> deadLetter(String topic, UUID event) {
        String dlt = topic + ".DLT";
        Map<String, Object> config =
                Map.of(
                        ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, ServiceKafka.bootstrapServers(),
                        ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                        ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(config)) {
            List<TopicPartition> partitions =
                    consumer.partitionsFor(dlt).stream()
                            .map(p -> new TopicPartition(dlt, p.partition()))
                            .toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            Map<TopicPartition, Long> end = consumer.endOffsets(partitions);
            List<ConsumerRecord<String, String>> records = new ArrayList<>();
            while (partitions.stream().anyMatch(p -> consumer.position(p) < end.get(p))) {
                consumer.poll(Duration.ofMillis(200)).forEach(records::add);
            }
            return records.stream()
                    .filter(r -> event.toString().equals(header(r.headers().lastHeader("ce_id"))))
                    .findFirst();
        }
    }

    private static @Nullable String header(@Nullable Header header) {
        return header == null ? null : new String(header.value(), UTF_8);
    }
}
