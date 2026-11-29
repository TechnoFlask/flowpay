package io.github.technoflask.flowpay.reporting;

import static java.nio.charset.StandardCharsets.UTF_8;

import io.github.technoflask.flowpay.contracts.events.payment.DisputeLost;
import io.github.technoflask.flowpay.contracts.events.payment.DisputeOpened;
import io.github.technoflask.flowpay.contracts.events.payment.DisputeWon;
import io.github.technoflask.flowpay.contracts.events.wallet.FundingCompleted;
import io.github.technoflask.flowpay.contracts.events.wallet.FundingDeclined;
import io.github.technoflask.flowpay.contracts.events.wallet.TransferCompleted;
import io.github.technoflask.flowpay.contracts.events.wallet.TransferDeclined;
import io.github.technoflask.flowpay.contracts.events.wallet.WalletProvisioned;
import io.github.technoflask.flowpay.platform.testing.ServiceKafka;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
import org.springframework.util.function.SingletonSupplier;
import tools.jackson.databind.json.JsonMapper;

/**
 * Publishes Wallet's and payment's events the way Debezium's Outbox Event Router does: a plain
 * producer, the aggregate ID as key and CloudEvents headers. Payloads are built from the producers'
 * own contract records, so a renamed field breaks these tests as it would break production.
 */
public final class Events {

    public static final String WALLET_TOPIC = WalletProvisioned.TOPIC;
    public static final String TRANSFER_TOPIC = TransferCompleted.TOPIC;
    public static final String DISPUTE_TOPIC = DisputeOpened.TOPIC;

    /** The Handle every provisioned test Wallet has. */
    public static final String HANDLE = "lucky.comet.04217@flowpay";

    private static final JsonMapper CONTRACTS = JsonMapper.builder().build();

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

    /** An event as the outbox relay publishes it; headers can be removed before sending. */
    public static ProducerRecord<String, String> event(
            String topic, UUID key, UUID id, String type, OffsetDateTime time, Object payload) {
        ProducerRecord<String, String> record =
                new ProducerRecord<>(topic, key.toString(), CONTRACTS.writeValueAsString(payload));
        record.headers()
                .add("ce_id", id.toString().getBytes(UTF_8))
                .add("ce_type", type.getBytes(UTF_8))
                .add("ce_eventversion", "1".getBytes(UTF_8))
                .add("ce_subject", key.toString().getBytes(UTF_8))
                .add("ce_time", time.toString().getBytes(UTF_8))
                .add("ce_specversion", "1.0".getBytes(UTF_8));
        return record;
    }

    public static ProducerRecord<String, String> fundingCompleted(
            UUID wallet, UUID id, OffsetDateTime time, String amount) {
        return fundingCompleted(wallet, id, time, amount, "INR");
    }

    public static ProducerRecord<String, String> fundingCompleted(
            UUID wallet, UUID id, OffsetDateTime time, String amount, String currency) {
        return event(
                WALLET_TOPIC,
                wallet,
                id,
                FundingCompleted.TYPE,
                time,
                new FundingCompleted(
                        UUID.randomUUID(), wallet, UUID.randomUUID(), amount, currency));
    }

    public static ProducerRecord<String, String> fundingDeclined(
            UUID wallet, UUID id, OffsetDateTime time) {
        return event(
                WALLET_TOPIC,
                wallet,
                id,
                FundingDeclined.TYPE,
                time,
                new FundingDeclined(
                        UUID.randomUUID(),
                        wallet,
                        UUID.randomUUID(),
                        "500.00",
                        "INR",
                        "WALLET_BALANCE_CAP_EXCEEDED"));
    }

    public static ProducerRecord<String, String> walletProvisioned(
            UUID wallet, UUID id, OffsetDateTime time) {
        return walletProvisioned(wallet, UUID.randomUUID(), id, time);
    }

    public static ProducerRecord<String, String> walletProvisioned(
            UUID wallet, UUID customer, UUID id, OffsetDateTime time) {
        return event(
                WALLET_TOPIC,
                wallet,
                id,
                WalletProvisioned.TYPE,
                time,
                new WalletProvisioned(wallet, customer, HANDLE));
    }

    public static ProducerRecord<String, String> transferCompleted(
            UUID transfer, UUID id, OffsetDateTime time, TransferCompleted payload) {
        return event(TRANSFER_TOPIC, transfer, id, TransferCompleted.TYPE, time, payload);
    }

    /** A Completed Transfer between two random Customers, with a note. */
    public static TransferCompleted transfer(UUID transfer, String amount) {
        return new TransferCompleted(
                transfer,
                UUID.randomUUID(),
                UUID.randomUUID(),
                "sender.otter.11111@flowpay",
                UUID.randomUUID(),
                UUID.randomUUID(),
                "recipient.heron.22222@flowpay",
                amount,
                "INR",
                "rent for november, flat 4B");
    }

    public static ProducerRecord<String, String> transferDeclined(
            UUID transfer, UUID id, OffsetDateTime time) {
        return event(
                TRANSFER_TOPIC,
                transfer,
                id,
                TransferDeclined.TYPE,
                time,
                new TransferDeclined(
                        transfer,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "recipient.heron.22222@flowpay",
                        "300.00",
                        "INR",
                        "INSUFFICIENT_FUNDS"));
    }

    /** Keyed by the disputed Top-up, as payment-service publishes them. */
    public static ProducerRecord<String, String> disputeOpened(
            UUID topUp, String dispute, String amount) {
        return disputeOpened(topUp, dispute, amount, "INR");
    }

    public static ProducerRecord<String, String> disputeOpened(
            UUID topUp, String dispute, String amount, String currency) {
        return event(
                DISPUTE_TOPIC,
                topUp,
                UUID.randomUUID(),
                DisputeOpened.TYPE,
                now(),
                new DisputeOpened(dispute, amount, currency));
    }

    public static ProducerRecord<String, String> disputeWon(
            UUID topUp, String dispute, String amount) {
        return event(
                DISPUTE_TOPIC,
                topUp,
                UUID.randomUUID(),
                DisputeWon.TYPE,
                now(),
                new DisputeWon(dispute, amount, "INR"));
    }

    public static ProducerRecord<String, String> disputeLost(
            UUID topUp, String dispute, String amount) {
        return event(
                DISPUTE_TOPIC,
                topUp,
                UUID.randomUUID(),
                DisputeLost.TYPE,
                now(),
                new DisputeLost(dispute, amount, "INR"));
    }

    /** A fresh Stripe-style dispute id. */
    public static String disputeId() {
        return "dp_" + UUID.randomUUID().toString().replace("-", "");
    }

    /** Now, at the database's precision. */
    public static OffsetDateTime now() {
        return OffsetDateTime.now().truncatedTo(ChronoUnit.MICROS);
    }

    /** Sends the event and waits for the broker to have it. */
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

    /** Whether the event is on the topic's dead-letter topic, reading all of it. */
    public static boolean deadLettered(String topic, UUID event) {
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
                    .anyMatch(
                            r -> event.toString().equals(header(r.headers().lastHeader("ce_id"))));
        }
    }

    private static @Nullable String header(@Nullable Header header) {
        return header == null ? null : new String(header.value(), UTF_8);
    }
}
