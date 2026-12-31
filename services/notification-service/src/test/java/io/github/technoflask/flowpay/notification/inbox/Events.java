package io.github.technoflask.flowpay.notification.inbox;

import static java.nio.charset.StandardCharsets.UTF_8;

import io.github.technoflask.flowpay.contracts.events.kyc.KycRejected;
import io.github.technoflask.flowpay.contracts.events.kyc.KycVerified;
import io.github.technoflask.flowpay.contracts.events.payment.TopUpRefunded;
import io.github.technoflask.flowpay.contracts.events.wallet.DisputeHoldForfeited;
import io.github.technoflask.flowpay.contracts.events.wallet.DisputeHoldPlaced;
import io.github.technoflask.flowpay.contracts.events.wallet.DisputeHoldReleased;
import io.github.technoflask.flowpay.contracts.events.wallet.FundingCompleted;
import io.github.technoflask.flowpay.contracts.events.wallet.FundingDeclined;
import io.github.technoflask.flowpay.contracts.events.wallet.TransferCompleted;
import io.github.technoflask.flowpay.contracts.events.wallet.TransferDeclined;
import io.github.technoflask.flowpay.contracts.events.wallet.WalletProvisioned;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.json.JsonMapper;

/**
 * Builds KYC's and Wallet's events the way Debezium's Outbox Event Router publishes them: the
 * aggregate ID as key and CloudEvents headers. Events with one key share a partition, so they
 * arrive in order. Payloads are built from the producers' own contract records, so a renamed field
 * breaks these tests as it would break production. {@link TestKafka} sends them.
 */
public final class Events {

    public static final String KYC_TOPIC = KycVerified.TOPIC;
    public static final String WALLET_TOPIC = WalletProvisioned.TOPIC;
    public static final String TRANSFER_TOPIC = TransferCompleted.TOPIC;

    public static final String TOP_UP_TOPIC = TopUpRefunded.TOPIC;

    private static final JsonMapper CONTRACTS = JsonMapper.builder().build();

    private Events() {}

    /**
     * An event as the outbox relay publishes it; headers can be removed or replaced before sending.
     */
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

    public static ProducerRecord<String, String> kycVerified(
            UUID applicationId, UUID id, OffsetDateTime time, UUID customerId) {
        return event(
                KYC_TOPIC,
                applicationId,
                id,
                KycVerified.TYPE,
                time,
                new KycVerified(customerId, time.toInstant()));
    }

    public static ProducerRecord<String, String> kycRejected(
            UUID applicationId, UUID id, OffsetDateTime time, UUID customerId) {
        return event(
                KYC_TOPIC,
                applicationId,
                id,
                KycRejected.TYPE,
                time,
                new KycRejected(customerId, time.toInstant()));
    }

    public static ProducerRecord<String, String> walletProvisioned(
            UUID walletId, UUID id, OffsetDateTime time, UUID customerId, String handle) {
        return event(
                WALLET_TOPIC,
                walletId,
                id,
                WalletProvisioned.TYPE,
                time,
                new WalletProvisioned(walletId, customerId, handle));
    }

    public static ProducerRecord<String, String> fundingCompleted(
            UUID walletId, UUID id, OffsetDateTime time, UUID customerId, String amount) {
        return fundingCompleted(walletId, id, time, customerId, amount, "INR");
    }

    public static ProducerRecord<String, String> fundingCompleted(
            UUID walletId,
            UUID id,
            OffsetDateTime time,
            UUID customerId,
            String amount,
            String currency) {
        return event(
                WALLET_TOPIC,
                walletId,
                id,
                FundingCompleted.TYPE,
                time,
                new FundingCompleted(UUID.randomUUID(), walletId, customerId, amount, currency));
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
                FundingDeclined.TYPE,
                time,
                new FundingDeclined(
                        UUID.randomUUID(), walletId, customerId, amount, "INR", reason));
    }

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
            @Nullable String note) {
        return event(
                TRANSFER_TOPIC,
                transferId,
                id,
                TransferCompleted.TYPE,
                time,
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
                        note));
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
                new TransferDeclined(
                        transferId,
                        UUID.randomUUID(),
                        senderCustomerId,
                        recipientHandle,
                        amount,
                        "INR",
                        reason));
    }

    /** A dispute holding back ₹{@code held} of a ₹{@code topUp} top-up. */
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
                new DisputeHoldPlaced(
                        UUID.randomUUID(),
                        walletId,
                        customerId,
                        held,
                        "INR",
                        topUp,
                        topUpOpenedAt));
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
                new DisputeHoldReleased(
                        UUID.randomUUID(),
                        walletId,
                        customerId,
                        held,
                        "INR",
                        topUp,
                        topUpOpenedAt));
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
                new DisputeHoldForfeited(
                        UUID.randomUUID(),
                        walletId,
                        customerId,
                        held,
                        "INR",
                        topUp,
                        topUpOpenedAt));
    }

    public static ProducerRecord<String, String> topUpRefunded(
            UUID topUpId, UUID id, OffsetDateTime time, UUID customerId, String amount) {
        return event(
                TOP_UP_TOPIC,
                topUpId,
                id,
                TopUpRefunded.TYPE,
                time,
                new TopUpRefunded(topUpId, customerId, amount, "INR"));
    }

    /** Now, at the database's precision. */
    public static OffsetDateTime now() {
        return OffsetDateTime.now().truncatedTo(ChronoUnit.MICROS);
    }
}
