package io.github.technoflask.flowpay.reporting.stock.api;

import static io.github.technoflask.flowpay.reporting.Events.DISPUTE_TOPIC;
import static io.github.technoflask.flowpay.reporting.Events.WALLET_TOPIC;
import static io.github.technoflask.flowpay.reporting.jooq.Tables.DISPUTE;
import static io.github.technoflask.flowpay.reporting.jooq.Tables.WALLET;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.technoflask.flowpay.contracts.events.wallet.WalletProvisioned;
import io.github.technoflask.flowpay.reporting.Events;
import io.github.technoflask.flowpay.reporting.Rows;
import io.github.technoflask.flowpay.reporting.ServiceTest;
import io.github.technoflask.flowpay.reporting.jooq.tables.records.DisputeRecord;
import io.github.technoflask.flowpay.reporting.stock.domain.DisputeStatus;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Arrays;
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
 * Provisioned Wallets and disputes become current counts (issue #68), from Kafka through the inbox
 * to the stock tables. A test that checks what didn't happen ends on an event that does, sent last
 * on the same key: one partition, so once it is in, everything sent before it was handled.
 */
@ExtendWith(OutputCaptureExtension.class)
class StockListenerTest extends ServiceTest {

    private static final Duration WITHIN = Duration.ofSeconds(20);

    @Autowired private DSLContext dsl;

    @Test
    void aProvisionedWalletIsCounted() {
        UUID wallet = UUID.randomUUID();
        Events.send(Events.walletProvisioned(wallet, UUID.randomUUID(), Events.now()));

        awaitWallet(wallet);
    }

    /** Issue #68: a redelivered WalletProvisioned doesn't count twice. */
    @Test
    void aRedeliveredWalletProvisionedCountsOnce() {
        UUID wallet = UUID.randomUUID();
        ProducerRecord<String, String> provisioned =
                Events.walletProvisioned(wallet, UUID.randomUUID(), Events.now());
        Events.send(provisioned);
        Events.send(provisioned);
        afterAllOn(wallet);

        assertThat(dsl.fetchCount(WALLET, WALLET.WALLET_ID.eq(wallet))).isEqualTo(1);
    }

    /** Wallets are counted, not events: one Wallet published twice, as two events, is one. */
    @Test
    void oneWalletUnderTwoEventIdsCountsOnce() {
        UUID wallet = UUID.randomUUID();
        Events.send(Events.walletProvisioned(wallet, UUID.randomUUID(), Events.now()));
        Events.send(Events.walletProvisioned(wallet, UUID.randomUUID(), Events.now()));
        afterAllOn(wallet);

        assertThat(dsl.fetchCount(WALLET, WALLET.WALLET_ID.eq(wallet))).isEqualTo(1);
    }

    /**
     * ADR-0014: the Wallet's Customer id and Handle are neither stored nor logged. Its Wallet id, a
     * random UUID naming no person, is the row's key.
     */
    @Test
    void aWalletLeavesNoPersonalDataBehind(CapturedOutput output) {
        UUID wallet = UUID.randomUUID();
        UUID customer = UUID.randomUUID();
        UUID event =
                Events.send(
                        Events.walletProvisioned(
                                wallet, customer, UUID.randomUUID(), Events.now()));
        awaitWallet(wallet);
        await().atMost(WITHIN)
                .until(() -> output.getAll().contains("Counted the Wallet of event " + event));

        String everyRow = Rows.everyRowAsText(dsl);
        for (String value : List.of(customer.toString(), Events.HANDLE)) {
            assertThat(everyRow).as("the database").doesNotContain(value);
            assertThat(output.getAll()).as("the logs").doesNotContain(value);
        }
    }

    @Test
    void otherWalletEventsCountNoWallet() {
        UUID wallet = UUID.randomUUID();
        UUID funding =
                Events.send(
                        Events.fundingCompleted(wallet, UUID.randomUUID(), Events.now(), "100.00"));
        afterAllOn(wallet);

        assertThat(dsl.fetchCount(WALLET, WALLET.WALLET_ID.eq(wallet))).isZero();
        assertThat(Events.deadLettered(WALLET_TOPIC, funding)).isFalse();
    }

    @Test
    void anOpenedDisputeIsRecordedWithItsAmount() {
        String dispute = Events.disputeId();
        Events.send(Events.disputeOpened(UUID.randomUUID(), dispute, "300.00"));

        DisputeRecord row = awaitDispute(dispute, DisputeStatus.OPEN);

        assertThat(row.getAmount()).isEqualByComparingTo(new BigDecimal("300.00"));
        assertThat(row.getCurrency()).isEqualTo("INR");
    }

    @Test
    void anOpenedDisputeThatIsWonIsWon() {
        UUID topUp = UUID.randomUUID();
        String dispute = Events.disputeId();
        Events.send(Events.disputeOpened(topUp, dispute, "300.00"));
        Events.send(Events.disputeWon(topUp, dispute, "300.00"));

        awaitDispute(dispute, DisputeStatus.WON);
    }

    /** Issue #68: DisputeWon arriving before DisputeOpened leaves the row WON. */
    @Test
    void aWinBeforeItsOpeningStaysWon() {
        UUID topUp = UUID.randomUUID();
        String dispute = Events.disputeId();
        Events.send(Events.disputeWon(topUp, dispute, "300.00"));
        Events.send(Events.disputeOpened(topUp, dispute, "300.00"));

        assertThat(statusAfterAll(topUp, dispute)).isEqualTo(DisputeStatus.WON);
    }

    /** Issue #68: LOST then WON gives one WON dispute (a late win). */
    @Test
    void aLateWinMovesALossToWon() {
        UUID topUp = UUID.randomUUID();
        String dispute = Events.disputeId();
        Events.send(Events.disputeOpened(topUp, dispute, "300.00"));
        Events.send(Events.disputeLost(topUp, dispute, "300.00"));
        Events.send(Events.disputeWon(topUp, dispute, "300.00"));

        awaitDispute(dispute, DisputeStatus.WON);
        assertThat(dsl.fetchCount(DISPUTE, DISPUTE.DISPUTE_ID.eq(dispute))).isEqualTo(1);
    }

    /** Issue #68: WON then LOST stays WON. */
    @Test
    void aLossAfterAWinStaysWon() {
        UUID topUp = UUID.randomUUID();
        String dispute = Events.disputeId();
        Events.send(Events.disputeWon(topUp, dispute, "300.00"));
        Events.send(Events.disputeLost(topUp, dispute, "300.00"));

        assertThat(statusAfterAll(topUp, dispute)).isEqualTo(DisputeStatus.WON);
    }

    /** Issue #68: counts are per dispute, never per event. */
    @Test
    void manyEventsForOneDisputeAreOneRow() {
        UUID topUp = UUID.randomUUID();
        String dispute = Events.disputeId();
        ProducerRecord<String, String> opened = Events.disputeOpened(topUp, dispute, "300.00");
        Events.send(opened);
        Events.send(opened);
        Events.send(Events.disputeLost(topUp, dispute, "300.00"));
        Events.send(Events.disputeLost(topUp, dispute, "300.00"));

        assertThat(statusAfterAll(topUp, dispute)).isEqualTo(DisputeStatus.LOST);
        assertThat(dsl.fetchCount(DISPUTE, DISPUTE.DISPUTE_ID.eq(dispute))).isEqualTo(1);
    }

    @Test
    void aDisputeWithAZeroAmountGoesToTheDlt() {
        UUID topUp = UUID.randomUUID();
        String dispute = Events.disputeId();
        UUID poison = Events.send(Events.disputeOpened(topUp, dispute, "0.00"));
        statusAfterAll(topUp, Events.disputeId());

        assertThat(dsl.fetchCount(DISPUTE, DISPUTE.DISPUTE_ID.eq(dispute))).isZero();
        assertThat(Events.deadLettered(DISPUTE_TOPIC, poison)).isTrue();
    }

    /** ADR-0004: INR only for now, so another currency is refused before the table's check. */
    @Test
    void aDisputeInACurrencyOtherThanInrGoesToTheDlt() {
        UUID topUp = UUID.randomUUID();
        String dispute = Events.disputeId();
        UUID poison = Events.send(Events.disputeOpened(topUp, dispute, "300.00", "USD"));
        statusAfterAll(topUp, Events.disputeId());

        assertThat(dsl.fetchCount(DISPUTE, DISPUTE.DISPUTE_ID.eq(dispute))).isZero();
        assertThat(Events.deadLettered(DISPUTE_TOPIC, poison)).isTrue();
    }

    /** ADR-0004: an INR amount has at most two decimals. */
    @Test
    void aDisputeWithAThirdDecimalGoesToTheDlt() {
        UUID topUp = UUID.randomUUID();
        String dispute = Events.disputeId();
        UUID poison = Events.send(Events.disputeOpened(topUp, dispute, "300.005"));
        statusAfterAll(topUp, Events.disputeId());

        assertThat(dsl.fetchCount(DISPUTE, DISPUTE.DISPUTE_ID.eq(dispute))).isZero();
        assertThat(Events.deadLettered(DISPUTE_TOPIC, poison)).isTrue();
    }

    @Test
    void aDisputeWithABlankIdGoesToTheDlt() {
        UUID topUp = UUID.randomUUID();
        UUID poison = Events.send(Events.disputeOpened(topUp, "", "300.00"));
        statusAfterAll(topUp, Events.disputeId());

        assertThat(Events.deadLettered(DISPUTE_TOPIC, poison)).isTrue();
    }

    private void awaitWallet(UUID wallet) {
        await().atMost(WITHIN).until(() -> dsl.fetchExists(WALLET, WALLET.WALLET_ID.eq(wallet)));
    }

    /**
     * Waits until every event sent before now on the key is handled: another Wallet is provisioned
     * on the same key, so the same partition, and awaited.
     */
    private void afterAllOn(UUID key) {
        UUID last = UUID.randomUUID();
        Events.send(
                Events.event(
                        WALLET_TOPIC,
                        key,
                        UUID.randomUUID(),
                        WalletProvisioned.TYPE,
                        Events.now(),
                        new WalletProvisioned(last, UUID.randomUUID(), Events.HANDLE)));
        awaitWallet(last);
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
        Events.send(Events.disputeOpened(topUp, last, "1.00"));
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
