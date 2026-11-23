package io.github.technoflask.flowpay.notification.inbox;

import static java.nio.charset.StandardCharsets.UTF_8;

import io.github.technoflask.flowpay.contracts.events.wallet.DisputeHoldForfeited;
import io.github.technoflask.flowpay.contracts.events.wallet.DisputeHoldPlaced;
import io.github.technoflask.flowpay.contracts.events.wallet.DisputeHoldReleased;
import io.github.technoflask.flowpay.contracts.events.wallet.TransferCompleted;
import io.github.technoflask.flowpay.contracts.events.wallet.TransferDeclined;
import io.github.technoflask.flowpay.platform.testing.ServiceKafka;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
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
import org.springframework.util.function.SingletonSupplier;
import tools.jackson.databind.json.JsonMapper;

/**
 * Publishes events the way Debezium's Outbox Event Router does: a plain producer, the aggregate ID
 * as key and CloudEvents headers. Events with one key share a partition, so they arrive in order.
 */
public final class Events {

    public static final String KYC_TOPIC = "flowpay.kyc.application";
    public static final String WALLET_TOPIC = "flowpay.wallet.wallet";
    public static final String TRANSFER_TOPIC = "flowpay.wallet.transfer";

    private static final Supplier<KafkaProducer<String, String>> PRODUCER =
            SingletonSupplier.of(
                    () ->
                            new KafkaProducer<>(
                                    Map.of(
                                            ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,
                                            ServiceKafka.bootstrapServers()),
                                    new StringSerializer(),
                                    new StringSerializer()));

    private Events() {}

    /**
     * An event as the outbox relay publishes it; headers can be removed or replaced before sending.
     */
    public static ProducerRecord<String, String> event(
            String topic, UUID key, UUID id, String type, OffsetDateTime time, String payload) {
        ProducerRecord<String, String> record =
                new ProducerRecord<>(topic, key.toString(), payload);
        record.headers()
                .add("ce_id", id.toString().getBytes(UTF_8))
                .add("ce_type", type.getBytes(UTF_8))
                .add("ce_eventversion", "1".getBytes(UTF_8))
                .add("ce_subject", key.toString().getBytes(UTF_8))
                .add("ce_time", time.toString().getBytes(UTF_8))
                .add("ce_specversion", "1.0".getBytes(UTF_8));
        return record;
    }

    public static ProducerRecord<String, String> kycVerified(
            UUID applicationId, UUID id, OffsetDateTime time, UUID customerId) {
        return event(
                KYC_TOPIC,
                applicationId,
                id,
                "flowpay.kyc.KycVerified",
                time,
                """
                {"customerId": "%s", "verifiedAt": "%s"}
                """
                        .formatted(customerId, time));
    }

    public static ProducerRecord<String, String> kycRejected(
            UUID applicationId, UUID id, OffsetDateTime time, UUID customerId) {
        return event(
                KYC_TOPIC,
                applicationId,
                id,
                "flowpay.kyc.KycRejected",
                time,
                """
                {"customerId": "%s", "rejectedAt": "%s"}
                """
                        .formatted(customerId, time));
    }

    public static ProducerRecord<String, String> walletProvisioned(
            UUID walletId, UUID id, OffsetDateTime time, UUID customerId, String handle) {
        return event(
                WALLET_TOPIC,
                walletId,
                id,
                "flowpay.wallet.WalletProvisioned",
                time,
                """
                {"walletId": "%s", "customerId": "%s", "handle": "%s"}
                """
                        .formatted(walletId, customerId, handle));
    }

    public static ProducerRecord<String, String> fundingCompleted(
            UUID walletId, UUID id, OffsetDateTime time, UUID customerId, String amount) {
        return event(
                WALLET_TOPIC,
                walletId,
                id,
                "flowpay.wallet.FundingCompleted",
                time,
                """
                {"fundingId": "%s", "walletId": "%s", "customerId": "%s", "amount": "%s",
                 "currency": "INR"}
                """
                        .formatted(UUID.randomUUID(), walletId, customerId, amount));
    }

    public static ProducerRecord<String, String> fundingDeclined(
            UUID walletId,
            UUID id,
            OffsetDateTime time,
            UUID customerId,
            String amount,
            String reason) {
        return event(
                WALLET_TOPIC,
                walletId,
                id,
                "flowpay.wallet.FundingDeclined",
                time,
                """
                {"fundingId": "%s", "walletId": "%s", "customerId": "%s", "amount": "%s",
                 "currency": "INR", "reason": "%s"}
                """
                        .formatted(UUID.randomUUID(), walletId, customerId, amount, reason));
    }

    /**
     * The Transfer events are built from wallet's own contract records, not written by hand, so a
     * renamed field breaks this test as it would break production.
     */
    private static final JsonMapper CONTRACTS = JsonMapper.builder().build();

    /** A Completed Transfer from one Customer to another, keyed by the Transfer. */
    public static ProducerRecord<String, String> transferCompleted(
            UUID transferId,
            UUID id,
            OffsetDateTime time,
            UUID senderCustomerId,
            String senderHandle,
            UUID recipientCustomerId,
            String recipientHandle,
            String amount,
            String note) {
        return event(
                TRANSFER_TOPIC,
                transferId,
                id,
                TransferCompleted.TYPE,
                time,
                CONTRACTS.writeValueAsString(
                        new TransferCompleted(
                                transferId,
                                UUID.randomUUID(),
                                senderCustomerId,
                                senderHandle,
                                UUID.randomUUID(),
                                recipientCustomerId,
                                recipientHandle,
                                amount,
                                "INR",
                                note)));
    }

    /** A dispute holding back ₹{@code held} of a ₹{@code topUp} top-up, built from the contract. */
    public static ProducerRecord<String, String> disputeHoldPlaced(
            UUID walletId,
            UUID id,
            OffsetDateTime time,
            UUID customerId,
            String held,
            String topUp,
            Instant topUpOpenedAt) {
        return event(
                WALLET_TOPIC,
                walletId,
                id,
                DisputeHoldPlaced.TYPE,
                time,
                CONTRACTS.writeValueAsString(
                        new DisputeHoldPlaced(
                                UUID.randomUUID(),
                                walletId,
                                customerId,
                                held,
                                "INR",
                                topUp,
                                topUpOpenedAt)));
    }

    /** As {@link #disputeHoldPlaced}, for a won dispute. */
    public static ProducerRecord<String, String> disputeHoldReleased(
            UUID walletId,
            UUID id,
            OffsetDateTime time,
            UUID customerId,
            String held,
            String topUp,
            Instant topUpOpenedAt) {
        return event(
                WALLET_TOPIC,
                walletId,
                id,
                DisputeHoldReleased.TYPE,
                time,
                CONTRACTS.writeValueAsString(
                        new DisputeHoldReleased(
                                UUID.randomUUID(),
                                walletId,
                                customerId,
                                held,
                                "INR",
                                topUp,
                                topUpOpenedAt)));
    }

    /** As {@link #disputeHoldPlaced}, for a lost dispute. */
    public static ProducerRecord<String, String> disputeHoldForfeited(
            UUID walletId,
            UUID id,
            OffsetDateTime time,
            UUID customerId,
            String held,
            String topUp,
            Instant topUpOpenedAt) {
        return event(
                WALLET_TOPIC,
                walletId,
                id,
                DisputeHoldForfeited.TYPE,
                time,
                CONTRACTS.writeValueAsString(
                        new DisputeHoldForfeited(
                                UUID.randomUUID(),
                                walletId,
                                customerId,
                                held,
                                "INR",
                                topUp,
                                topUpOpenedAt)));
    }

    /** A Declined Transfer, with the reason as the sender may see it. */
    public static ProducerRecord<String, String> transferDeclined(
            UUID transferId,
            UUID id,
            OffsetDateTime time,
            UUID senderCustomerId,
            String recipientHandle,
            String amount,
            String reason) {
        return event(
                TRANSFER_TOPIC,
                transferId,
                id,
                TransferDeclined.TYPE,
                time,
                CONTRACTS.writeValueAsString(
                        new TransferDeclined(
                                transferId,
                                UUID.randomUUID(),
                                senderCustomerId,
                                recipientHandle,
                                amount,
                                "INR",
                                reason)));
    }

    /** Now, at the database's precision. */
    public static OffsetDateTime now() {
        return OffsetDateTime.now().truncatedTo(ChronoUnit.MICROS);
    }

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

    /** Reads the whole dead-letter topic for the event. */
    public static Optional<ConsumerRecord<String, String>> deadLetter(String topic, UUID event) {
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

    public static Optional<String> header(ConsumerRecord<?, ?> record, String name) {
        return Optional.ofNullable(header(record.headers().lastHeader(name)));
    }

    private static String header(Header header) {
        return header == null ? null : new String(header.value(), UTF_8);
    }
}
