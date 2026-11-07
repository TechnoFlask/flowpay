import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;

/**
 * Re-drives a dead-letter topic: every record not yet re-driven goes back to its original topic
 * with its key, value and CloudEvents headers, minus Spring Kafka's kafka_dlt-* headers. Run by
 * redrive-dlt.sh; see infra/README.md.
 *
 * <p>Progress is the committed offset of the consumer group flowpay-dlt-redrive, so each run picks
 * up after the last. The DLT is read up to its end as of the start of the run. A redelivered event
 * reaches every consumer group of the topic; those that already processed it skip it by their
 * inbox.
 *
 * <p>Usage: java -cp '/kafka/libs/*' RedriveDlt.java <dlt-topic> [--dry-run]
 */
public class RedriveDlt {

    private static final String DLT_SUFFIX = ".DLT";
    private static final String GROUP = "flowpay-dlt-redrive";

    public static void main(String[] args) {
        if (args.length < 1 || !args[0].endsWith(DLT_SUFFIX)) {
            System.err.println("Usage: RedriveDlt <topic>" + DLT_SUFFIX + " [--dry-run]");
            System.exit(2);
        }
        String dlt = args[0];
        boolean dryRun = args.length > 1 && args[1].equals("--dry-run");
        String bootstrapServers = System.getenv().getOrDefault("BOOTSTRAP_SERVERS", "kafka:9092");

        try (KafkaConsumer<byte[], byte[]> consumer =
                        new KafkaConsumer<>(
                                Map.of(
                                        ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers,
                                        ConsumerConfig.GROUP_ID_CONFIG, GROUP,
                                        ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false,
                                        ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest"),
                                new ByteArrayDeserializer(),
                                new ByteArrayDeserializer());
                KafkaProducer<byte[], byte[]> producer =
                        new KafkaProducer<>(
                                Map.of(
                                        ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers,
                                        ProducerConfig.ACKS_CONFIG, "all",
                                        ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true),
                                new ByteArraySerializer(),
                                new ByteArraySerializer())) {
            List<TopicPartition> partitions =
                    consumer.partitionsFor(dlt).stream()
                            .map(info -> new TopicPartition(dlt, info.partition()))
                            .toList();
            consumer.assign(partitions);
            Map<TopicPartition, Long> end = consumer.endOffsets(partitions);

            List<ConsumerRecord<byte[], byte[]>> records = new ArrayList<>();
            while (partitions.stream().anyMatch(p -> consumer.position(p) < end.get(p))) {
                for (ConsumerRecord<byte[], byte[]> record : consumer.poll(Duration.ofSeconds(1))) {
                    if (record.offset() < end.get(new TopicPartition(dlt, record.partition()))) {
                        records.add(record);
                    }
                }
            }

            for (ConsumerRecord<byte[], byte[]> record : records) {
                String target =
                        header(record, "kafka_dlt-original-topic")
                                .orElse(dlt.substring(0, dlt.length() - DLT_SUFFIX.length()));
                System.out.printf(
                        "%s %s-%d@%d -> %s: %s %s (group %s; %s)%n",
                        dryRun ? "would re-drive" : "re-driving",
                        dlt,
                        record.partition(),
                        record.offset(),
                        target,
                        header(record, "ce_type").orElse("?"),
                        header(record, "ce_id").orElse("?"),
                        header(record, "kafka_dlt-original-consumer-group").orElse("?"),
                        header(record, "kafka_dlt-exception-message").orElse("?"));
                if (!dryRun) {
                    RecordHeaders headers = new RecordHeaders();
                    for (Header header : record.headers()) {
                        if (!header.key().startsWith("kafka_dlt-")) {
                            headers.add(header);
                        }
                    }
                    producer.send(
                            new ProducerRecord<>(
                                    target, null, record.key(), record.value(), headers));
                }
            }

            if (dryRun) {
                System.out.printf("Dry run: %d records, nothing sent%n", records.size());
                return;
            }
            producer.flush();
            Map<TopicPartition, OffsetAndMetadata> offsets = new HashMap<>();
            end.forEach((partition, offset) -> offsets.put(partition, new OffsetAndMetadata(offset)));
            consumer.commitSync(offsets);
            System.out.printf("Re-drove %d records from %s%n", records.size(), dlt);
        }
    }

    private static Optional<String> header(ConsumerRecord<?, ?> record, String name) {
        Header header = record.headers().lastHeader(name);
        return header == null || header.value() == null
                ? Optional.empty()
                : Optional.of(new String(header.value(), StandardCharsets.UTF_8));
    }
}
