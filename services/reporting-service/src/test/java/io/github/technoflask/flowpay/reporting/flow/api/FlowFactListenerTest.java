package io.github.technoflask.flowpay.reporting.flow.api;

import static io.github.technoflask.flowpay.reporting.flow.Events.TRANSFER_TOPIC;
import static io.github.technoflask.flowpay.reporting.flow.Events.WALLET_TOPIC;
import static io.github.technoflask.flowpay.reporting.jooq.Tables.FUNDING_FACT;
import static io.github.technoflask.flowpay.reporting.jooq.Tables.TRANSFER_FACT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.jooq.impl.DSL.field;

import io.github.technoflask.flowpay.contracts.events.wallet.TransferCompleted;
import io.github.technoflask.flowpay.reporting.ServiceTest;
import io.github.technoflask.flowpay.reporting.flow.Events;
import io.github.technoflask.flowpay.reporting.jooq.tables.records.FundingFactRecord;
import io.github.technoflask.flowpay.reporting.jooq.tables.records.TransferFactRecord;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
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
 * fact tables. Each test ends on an event that is recorded, sent last on the same key: one
 * partition, so once it is in, everything sent before it was handled.
 */
@ExtendWith(OutputCaptureExtension.class)
class FlowFactListenerTest extends ServiceTest {

    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);
    private static final Duration WITHIN = Duration.ofSeconds(20);

    @Autowired private DSLContext dsl;

    @Test
    void aCompletedFundingIsRecordedAsAPayIn() {
        UUID wallet = UUID.randomUUID();
        OffsetDateTime time = OffsetDateTime.of(2026, 11, 25, 14, 7, 12, 0, IST);
        UUID event =
                Events.send(Events.fundingCompleted(wallet, UUID.randomUUID(), time, "1500.50"));

        FundingFactRecord fact = awaitFunding(event);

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
        awaitFunding(
                Events.send(
                        Events.fundingCompleted(wallet, UUID.randomUUID(), Events.now(), "1.00")));

        assertThat(dsl.fetchCount(FUNDING_FACT, FUNDING_FACT.EVENT_ID.eq(event))).isEqualTo(1);
    }

    /** Issue #67: its day is the event's own, not the day it was consumed. */
    @Test
    void anEventAMinuteBeforeMidnightInIndiaLandsOnThatDay() {
        LocalDate yesterday = LocalDate.now(IST).minusDays(1);
        OffsetDateTime lateEvening = yesterday.atTime(23, 59, 30).atOffset(IST);
        UUID event =
                Events.send(
                        Events.fundingCompleted(
                                UUID.randomUUID(), UUID.randomUUID(), lateEvening, "250.00"));
        awaitFunding(event);

        // As the summary will read it: the day is derived from the slot, never stored.
        LocalDate day =
                dsl.select(field("(slot AT TIME ZONE 'Asia/Kolkata')::date", LocalDate.class))
                        .from(FUNDING_FACT)
                        .where(FUNDING_FACT.EVENT_ID.eq(event))
                        .fetchSingle()
                        .value1();

        assertThat(day).isEqualTo(yesterday);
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

        TransferFactRecord fact = awaitTransfer(event);
        await().atMost(WITHIN).until(() -> output.getAll().contains("Recorded event " + event));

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
        String everyRow = everyRowAsText();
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
        awaitFunding(
                Events.send(
                        Events.fundingCompleted(wallet, UUID.randomUUID(), Events.now(), "1.00")));

        assertThat(dsl.fetchCount(FUNDING_FACT, FUNDING_FACT.EVENT_ID.in(declined, provisioned)))
                .isZero();
        assertThat(Events.deadLettered(WALLET_TOPIC, declined)).isFalse();
        assertThat(Events.deadLettered(WALLET_TOPIC, provisioned)).isFalse();
    }

    @Test
    void aDeclinedTransferIsSkipped() {
        UUID transfer = UUID.randomUUID();
        UUID declined =
                Events.send(Events.transferDeclined(transfer, UUID.randomUUID(), Events.now()));
        awaitTransfer(
                Events.send(
                        Events.transferCompleted(
                                transfer,
                                UUID.randomUUID(),
                                Events.now(),
                                Events.transfer(transfer, "1.00"))));

        assertThat(dsl.fetchCount(TRANSFER_FACT, TRANSFER_FACT.EVENT_ID.eq(declined))).isZero();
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
        awaitFunding(
                Events.send(
                        Events.fundingCompleted(wallet, UUID.randomUUID(), Events.now(), "1.00")));

        assertThat(dsl.fetchCount(FUNDING_FACT, FUNDING_FACT.EVENT_ID.eq(poison))).isZero();
        assertThat(Events.deadLettered(WALLET_TOPIC, poison)).isTrue();
    }

    @Test
    void aZeroAmountGoesToTheDlt() {
        UUID wallet = UUID.randomUUID();
        UUID poison =
                Events.send(
                        Events.fundingCompleted(wallet, UUID.randomUUID(), Events.now(), "0.00"));
        awaitFunding(
                Events.send(
                        Events.fundingCompleted(wallet, UUID.randomUUID(), Events.now(), "1.00")));

        assertThat(Events.deadLettered(WALLET_TOPIC, poison)).isTrue();
    }

    private FundingFactRecord awaitFunding(UUID event) {
        return await().atMost(WITHIN)
                .until(
                        () -> dsl.fetchOptional(FUNDING_FACT, FUNDING_FACT.EVENT_ID.eq(event)),
                        Optional::isPresent)
                .orElseThrow();
    }

    private TransferFactRecord awaitTransfer(UUID event) {
        return await().atMost(WITHIN)
                .until(
                        () -> dsl.fetchOptional(TRANSFER_FACT, TRANSFER_FACT.EVENT_ID.eq(event)),
                        Optional::isPresent)
                .orElseThrow();
    }

    /** Every row of every table in the schema, as JSON text: whatever a later table adds. */
    private String everyRowAsText() {
        List<String> tables =
                dsl.fetch(
                                """
                                SELECT tablename FROM pg_tables
                                 WHERE schemaname = 'public' AND tablename <> 'flyway_schema_history'
                                """)
                        .getValues(0, String.class);
        StringBuilder rows = new StringBuilder();
        for (String table : tables) {
            dsl.fetch("SELECT row_to_json(t)::text FROM " + table + " t")
                    .getValues(0, String.class)
                    .forEach(rows::append);
        }
        return rows.toString();
    }
}
