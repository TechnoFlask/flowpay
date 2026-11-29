package io.github.technoflask.flowpay.reporting.flow.api;

import static io.github.technoflask.flowpay.reporting.Events.TRANSFER_TOPIC;
import static io.github.technoflask.flowpay.reporting.Events.WALLET_TOPIC;
import static io.github.technoflask.flowpay.reporting.jooq.Tables.FLOW_FACT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.technoflask.flowpay.contracts.events.wallet.TransferCompleted;
import io.github.technoflask.flowpay.reporting.Events;
import io.github.technoflask.flowpay.reporting.Rows;
import io.github.technoflask.flowpay.reporting.ServiceTest;
import io.github.technoflask.flowpay.reporting.jooq.tables.records.FlowFactRecord;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Completed Fundings and Transfers become facts (issue #67), from Kafka through the inbox to the
 * fact table. Each test ends on an event that is recorded, sent last on the same key: one
 * partition, so once it is in, everything sent before it was handled. The day a fact lands on is
 * the summary's to find, and {@code SummaryApiTest} checks it through that read.
 */
@ExtendWith(OutputCaptureExtension.class)
class FlowFactListenerTest extends ServiceTest {

    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);
    private static final Duration WITHIN = Duration.ofSeconds(20);

    /** The stored flow codes, pinned by {@code FlowFactRepositoryTest}. */
    private static final short FUNDING = 1;

    private static final short TRANSFER = 2;

    @Autowired private DSLContext dsl;

    @Test
    void aCompletedFundingIsRecordedAsAPayIn() {
        UUID wallet = UUID.randomUUID();
        OffsetDateTime time = OffsetDateTime.of(2026, 11, 25, 14, 7, 12, 0, IST);
        UUID event =
                Events.send(Events.fundingCompleted(wallet, UUID.randomUUID(), time, "1500.50"));

        FlowFactRecord fact = awaitFact(event);

        assertThat(fact.getFlow()).isEqualTo(FUNDING);
        assertThat(fact.getSlot()).isEqualTo(OffsetDateTime.of(2026, 11, 25, 14, 0, 0, 0, IST));
        assertThat(fact.getAmount()).isEqualByComparingTo(new BigDecimal("1500.50"));
        assertThat(fact.getCurrency()).isEqualTo("INR");
    }

    @Test
    void aRedeliveredEventAddsNoRow() {
        UUID wallet = UUID.randomUUID();
        ProducerRecord<String, String> funding =
                Events.fundingCompleted(wallet, UUID.randomUUID(), Events.now(), "100.00");
        UUID event = Events.send(funding);
        Events.send(funding);
        awaitFact(
                Events.send(
                        Events.fundingCompleted(wallet, UUID.randomUUID(), Events.now(), "1.00")));

        assertThat(dsl.fetchCount(FLOW_FACT, FLOW_FACT.EVENT_ID.eq(event))).isEqualTo(1);
    }

    /**
     * Issue #67, ADR-0014: a Transfer's Customer IDs, Wallet IDs, Handles, note and its own id
     * reach neither the database nor the logs.
     */
    @Test
    void aTransferLeavesNoPersonalDataBehind(CapturedOutput output) {
        UUID transferId = UUID.randomUUID();
        TransferCompleted transfer = Events.transfer(transferId, "300.00");
        UUID event =
                Events.send(
                        Events.transferCompleted(
                                transferId, UUID.randomUUID(), Events.now(), transfer));

        FlowFactRecord fact = awaitFact(event);
        await().atMost(WITHIN).until(() -> output.getAll().contains("Recorded event " + event));

        assertThat(fact.getFlow()).isEqualTo(TRANSFER);
        assertThat(fact.getAmount()).isEqualByComparingTo(new BigDecimal("300.00"));
        List<String> personal =
                List.of(
                        transfer.transferId().toString(),
                        transfer.senderWalletId().toString(),
                        transfer.senderCustomerId().toString(),
                        transfer.senderHandle(),
                        transfer.recipientWalletId().toString(),
                        transfer.recipientCustomerId().toString(),
                        transfer.recipientHandle(),
                        transfer.note());
        String everyRow = Rows.everyRowAsText(dsl);
        String logs = output.getAll();
        for (String value : personal) {
            assertThat(everyRow).as("the database").doesNotContain(value);
            assertThat(logs).as("the logs").doesNotContain(value);
        }
    }

    @Test
    void otherWalletEventsAreSkipped() {
        UUID wallet = UUID.randomUUID();
        UUID declined =
                Events.send(Events.fundingDeclined(wallet, UUID.randomUUID(), Events.now()));
        UUID provisioned =
                Events.send(Events.walletProvisioned(wallet, UUID.randomUUID(), Events.now()));
        awaitFact(
                Events.send(
                        Events.fundingCompleted(wallet, UUID.randomUUID(), Events.now(), "1.00")));

        assertThat(dsl.fetchCount(FLOW_FACT, FLOW_FACT.EVENT_ID.in(declined, provisioned)))
                .isZero();
        assertThat(Events.deadLettered(WALLET_TOPIC, declined)).isFalse();
        assertThat(Events.deadLettered(WALLET_TOPIC, provisioned)).isFalse();
    }

    @Test
    void aDeclinedTransferIsSkipped() {
        UUID transfer = UUID.randomUUID();
        UUID declined =
                Events.send(Events.transferDeclined(transfer, UUID.randomUUID(), Events.now()));
        awaitFact(
                Events.send(
                        Events.transferCompleted(
                                transfer,
                                UUID.randomUUID(),
                                Events.now(),
                                Events.transfer(transfer, "1.00"))));

        assertThat(dsl.fetchCount(FLOW_FACT, FLOW_FACT.EVENT_ID.eq(declined))).isZero();
        assertThat(Events.deadLettered(TRANSFER_TOPIC, declined)).isFalse();
    }

    /** Its day can only be its own, so no other time stands in: the DLT, at once. */
    @Test
    void anEventWithoutATimeGoesToTheDlt() {
        UUID wallet = UUID.randomUUID();
        ProducerRecord<String, String> timeless =
                Events.fundingCompleted(wallet, UUID.randomUUID(), Events.now(), "100.00");
        timeless.headers().remove("ce_time");
        UUID poison = Events.send(timeless);
        awaitFact(
                Events.send(
                        Events.fundingCompleted(wallet, UUID.randomUUID(), Events.now(), "1.00")));

        assertThat(dsl.fetchCount(FLOW_FACT, FLOW_FACT.EVENT_ID.eq(poison))).isZero();
        assertThat(Events.deadLettered(WALLET_TOPIC, poison)).isTrue();
    }

    @Test
    void aZeroAmountGoesToTheDlt() {
        assertPoison(
                Events.fundingCompleted(
                        UUID.randomUUID(), UUID.randomUUID(), Events.now(), "0.00"));
    }

    /** ADR-0004: INR only for now, so another currency is refused before the table's check. */
    @Test
    void aCurrencyOtherThanInrGoesToTheDlt() {
        assertPoison(
                Events.fundingCompleted(
                        UUID.randomUUID(), UUID.randomUUID(), Events.now(), "100.00", "USD"));
    }

    /** ADR-0004: an INR amount has at most two decimals. */
    @Test
    void aThirdDecimalGoesToTheDlt() {
        assertPoison(
                Events.fundingCompleted(
                        UUID.randomUUID(), UUID.randomUUID(), Events.now(), "100.005"));
    }

    /** Sends the event, then one that is recorded on its key: the first is dead-lettered. */
    private void assertPoison(ProducerRecord<String, String> funding) {
        UUID wallet = UUID.fromString(funding.key());
        UUID poison = Events.send(funding);
        awaitFact(
                Events.send(
                        Events.fundingCompleted(wallet, UUID.randomUUID(), Events.now(), "1.00")));

        assertThat(dsl.fetchCount(FLOW_FACT, FLOW_FACT.EVENT_ID.eq(poison))).isZero();
        assertThat(Events.deadLettered(WALLET_TOPIC, poison)).isTrue();
    }

    private FlowFactRecord awaitFact(UUID event) {
        return await().atMost(WITHIN)
                .until(
                        () -> dsl.fetchOptional(FLOW_FACT, FLOW_FACT.EVENT_ID.eq(event)),
                        Optional::isPresent)
                .orElseThrow();
    }
}
