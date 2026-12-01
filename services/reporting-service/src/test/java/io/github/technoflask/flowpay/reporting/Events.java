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
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.apache.kafka.clients.producer.ProducerRecord;
import tools.jackson.databind.json.JsonMapper;

/**
 * Builds Wallet's and payment's events the way Debezium's Outbox Event Router publishes them: the
 * aggregate ID as key and CloudEvents headers. Payloads are built from the producers' own contract
 * records, so a renamed field breaks these tests as it would break production. {@link TestKafka}
 * sends them.
 */
public final class Events {

    public static final String WALLET_TOPIC = WalletProvisioned.TOPIC;
    public static final String TRANSFER_TOPIC = TransferCompleted.TOPIC;
    public static final String DISPUTE_TOPIC = DisputeOpened.TOPIC;

    /** The Handle every provisioned test Wallet has. */
    public static final String HANDLE = "lucky.comet.04217@flowpay";

    private static final JsonMapper CONTRACTS = JsonMapper.builder().build();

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
        return walletProvisionedOn(
                wallet, id, time, new WalletProvisioned(wallet, customer, HANDLE));
    }

    /**
     * A WalletProvisioned under any key, so a test can put another Wallet's on the same partition.
     */
    public static ProducerRecord<String, String> walletProvisionedOn(
            UUID key, UUID id, OffsetDateTime time, WalletProvisioned payload) {
        return event(WALLET_TOPIC, key, id, WalletProvisioned.TYPE, time, payload);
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
}
