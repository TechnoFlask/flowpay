package io.github.technoflask.flowpay.reporting.stock.api;

import static io.github.technoflask.flowpay.reporting.Events.DISPUTE_TOPIC;
import static io.github.technoflask.flowpay.reporting.jooq.Tables.DISPUTE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.technoflask.flowpay.platform.events.NonRetryableEventException;
import io.github.technoflask.flowpay.reporting.Events;
import io.github.technoflask.flowpay.reporting.ServiceTest;
import io.github.technoflask.flowpay.reporting.TestKafka;
import io.github.technoflask.flowpay.reporting.jooq.tables.records.DisputeRecord;
import io.github.technoflask.flowpay.reporting.stock.domain.DisputeStatus;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Dispute events become the dispute counts (issue #68), from Kafka through the inbox to the {@code
 * dispute} table. A test that checks what didn't happen ends on an event that does, sent last on
 * the same key: one partition, so once it is in, everything sent before it was handled.
 */
class DisputeListenerTest extends ServiceTest {

    private static final Duration WITHIN = Duration.ofSeconds(20);

    @Autowired private DSLContext dsl;

    @Test
    void anOpenedDisputeIsRecordedWithItsAmount() {
        String dispute = Events.disputeId();
        TestKafka.send(Events.disputeOpened(UUID.randomUUID(), dispute, "300.00"));

        DisputeRecord row = awaitDispute(dispute, DisputeStatus.OPEN);

        assertThat(row.getAmount()).isEqualByComparingTo(new BigDecimal("300.00"));
        assertThat(row.getCurrency()).isEqualTo("INR");
    }

    @Test
    void anOpenedDisputeThatIsWonIsWon() {
        UUID topUp = UUID.randomUUID();
        String dispute = Events.disputeId();
        TestKafka.send(Events.disputeOpened(topUp, dispute, "300.00"));
        TestKafka.send(Events.disputeWon(topUp, dispute, "300.00"));

        awaitDispute(dispute, DisputeStatus.WON);
    }

    /** Issue #68: DisputeWon arriving before DisputeOpened leaves the row WON. */
    @Test
    void aWinBeforeItsOpeningStaysWon() {
        UUID topUp = UUID.randomUUID();
        String dispute = Events.disputeId();
        TestKafka.send(Events.disputeWon(topUp, dispute, "300.00"));
        TestKafka.send(Events.disputeOpened(topUp, dispute, "300.00"));

        assertThat(statusAfterAll(topUp, dispute)).isEqualTo(DisputeStatus.WON);
    }

    /** Issue #68: LOST then WON gives one WON dispute (a late win). */
    @Test
    void aLateWinMovesALossToWon() {
        UUID topUp = UUID.randomUUID();
        String dispute = Events.disputeId();
        TestKafka.send(Events.disputeOpened(topUp, dispute, "300.00"));
        TestKafka.send(Events.disputeLost(topUp, dispute, "300.00"));
        TestKafka.send(Events.disputeWon(topUp, dispute, "300.00"));

        awaitDispute(dispute, DisputeStatus.WON);
        assertThat(dsl.fetchCount(DISPUTE, DISPUTE.DISPUTE_ID.eq(dispute))).isEqualTo(1);
    }

    /** Issue #68: WON then LOST stays WON. */
    @Test
    void aLossAfterAWinStaysWon() {
        UUID topUp = UUID.randomUUID();
        String dispute = Events.disputeId();
        TestKafka.send(Events.disputeWon(topUp, dispute, "300.00"));
        TestKafka.send(Events.disputeLost(topUp, dispute, "300.00"));

        assertThat(statusAfterAll(topUp, dispute)).isEqualTo(DisputeStatus.WON);
    }

    /** Issue #68: counts are per dispute, never per event. */
    @Test
    void manyEventsForOneDisputeAreOneRow() {
        UUID topUp = UUID.randomUUID();
        String dispute = Events.disputeId();
        ProducerRecord<String, String> opened = Events.disputeOpened(topUp, dispute, "300.00");
        TestKafka.send(opened);
        TestKafka.send(opened);
        TestKafka.send(Events.disputeLost(topUp, dispute, "300.00"));
        TestKafka.send(Events.disputeLost(topUp, dispute, "300.00"));

        assertThat(statusAfterAll(topUp, dispute)).isEqualTo(DisputeStatus.LOST);
        assertThat(dsl.fetchCount(DISPUTE, DISPUTE.DISPUTE_ID.eq(dispute))).isEqualTo(1);
    }

    @Test
    void aDisputeWithAZeroAmountGoesToTheDlt() {
        assertPoison(Events.disputeOpened(UUID.randomUUID(), Events.disputeId(), "0.00"));
    }

    /** ADR-0004: INR only for now, so another currency is refused before the table's check. */
    @Test
    void aDisputeInACurrencyOtherThanInrGoesToTheDlt() {
        assertPoison(Events.disputeOpened(UUID.randomUUID(), Events.disputeId(), "300.00", "USD"));
    }

    /** ADR-0004: an INR amount has at most two decimals. */
    @Test
    void aDisputeWithAThirdDecimalGoesToTheDlt() {
        assertPoison(Events.disputeOpened(UUID.randomUUID(), Events.disputeId(), "300.005"));
    }

    /** Refused by the payload, so at once: {@code Dispute} refusing it would be retried first. */
    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void aDisputeWithABlankIdGoesToTheDltAtOnce(String blank) {
        UUID poison = assertPoison(Events.disputeOpened(UUID.randomUUID(), blank, "300.00"));

        assertThat(TestKafka.deadLetterCause(DISPUTE_TOPIC, poison))
                .contains(NonRetryableEventException.class.getName());
    }

    private UUID assertPoison(ProducerRecord<String, String> opened) {
        int before = dsl.fetchCount(DISPUTE);
        UUID poison = TestKafka.send(opened);
        String last = Events.disputeId();
        TestKafka.send(Events.disputeOpened(UUID.fromString(opened.key()), last, "1.00"));
        awaitDispute(last, DisputeStatus.OPEN);

        assertThat(dsl.fetchCount(DISPUTE)).as("only the last one's row").isEqualTo(before + 1);
        assertThat(TestKafka.deadLettered(DISPUTE_TOPIC, poison)).isTrue();
        return poison;
    }

    private DisputeRecord awaitDispute(String dispute, DisputeStatus status) {
        return await().atMost(WITHIN)
                .until(
                        () ->
                                dsl.fetchOptional(
                                        DISPUTE,
                                        DISPUTE.DISPUTE_ID
                                                .eq(dispute)
                                                .and(DISPUTE.STATUS.eq((short) status.getRank()))),
                        Optional::isPresent)
                .orElseThrow();
    }

    /**
     * The dispute's status once every event sent before now on the Top-up's key is handled: a last,
     * unrelated dispute is opened on the same key and awaited.
     */
    private DisputeStatus statusAfterAll(UUID topUp, String dispute) {
        String last = Events.disputeId();
        TestKafka.send(Events.disputeOpened(topUp, last, "1.00"));
        awaitDispute(last, DisputeStatus.OPEN);
        return dsl.fetchOptional(DISPUTE, DISPUTE.DISPUTE_ID.eq(dispute))
                .map(row -> statusOfRank(row.getStatus()))
                .orElse(null);
    }

    private static DisputeStatus statusOfRank(int rank) {
        return Arrays.stream(DisputeStatus.values())
                .filter(status -> status.getRank() == rank)
                .findFirst()
                .orElseThrow();
    }
}
