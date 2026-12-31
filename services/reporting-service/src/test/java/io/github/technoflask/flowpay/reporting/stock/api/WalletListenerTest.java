package io.github.technoflask.flowpay.reporting.stock.api;

import static io.github.technoflask.flowpay.reporting.Events.WALLET_TOPIC;
import static io.github.technoflask.flowpay.reporting.jooq.Tables.WALLET;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.technoflask.flowpay.contracts.events.wallet.WalletProvisioned;
import io.github.technoflask.flowpay.reporting.Events;
import io.github.technoflask.flowpay.reporting.Rows;
import io.github.technoflask.flowpay.reporting.ServiceTest;
import io.github.technoflask.flowpay.reporting.TestKafka;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Provisioned Wallets become the Wallet count (issue #68), from Kafka through the inbox to the
 * {@code wallet} table. A test that checks what didn't happen ends on an event that does, sent last
 * on the same key: one partition, so once it is in, everything sent before it was handled.
 */
@ExtendWith(OutputCaptureExtension.class)
class WalletListenerTest extends ServiceTest {

    private static final Duration WITHIN = Duration.ofSeconds(20);

    @Autowired private DSLContext dsl;

    @Test
    void aProvisionedWalletIsCounted() {
        UUID wallet = UUID.randomUUID();
        TestKafka.send(Events.walletProvisioned(wallet, UUID.randomUUID(), Events.now()));

        awaitWallet(wallet);
    }

    /** The event's own India day: 19:00 UTC on the 30th is already the 1st there. */
    @Test
    void aWalletKeepsTheIndiaDayItWasOpened() {
        UUID wallet = UUID.randomUUID();
        OffsetDateTime openedAt = OffsetDateTime.parse("2026-11-30T19:00:00Z");
        TestKafka.send(Events.walletProvisioned(wallet, UUID.randomUUID(), openedAt));
        awaitWallet(wallet);

        assertThat(dsl.fetchValue(WALLET.OPENED_ON, WALLET.WALLET_ID.eq(wallet)))
                .isEqualTo(LocalDate.parse("2026-12-01"));
    }

    /**
     * The inbox alone stops a redelivered event: under the same event id the second delivery names
     * another Wallet, which the table's own key would let in.
     */
    @Test
    void aRedeliveredEventIsSkippedByTheInbox() {
        UUID event = UUID.randomUUID();
        UUID wallet = UUID.randomUUID();
        UUID otherWallet = UUID.randomUUID();
        TestKafka.send(provisionedOn(wallet, event, wallet));
        TestKafka.send(provisionedOn(wallet, event, otherWallet));
        afterAllOn(wallet);

        assertThat(dsl.fetchExists(WALLET, WALLET.WALLET_ID.eq(wallet))).isTrue();
        assertThat(dsl.fetchExists(WALLET, WALLET.WALLET_ID.eq(otherWallet))).isFalse();
    }

    /** Wallets are counted, not events: one Wallet published twice, as two events, is one. */
    @Test
    void oneWalletUnderTwoEventIdsCountsOnce() {
        UUID wallet = UUID.randomUUID();
        TestKafka.send(Events.walletProvisioned(wallet, UUID.randomUUID(), Events.now()));
        TestKafka.send(Events.walletProvisioned(wallet, UUID.randomUUID(), Events.now()));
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
                TestKafka.send(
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
                TestKafka.send(
                        Events.fundingCompleted(wallet, UUID.randomUUID(), Events.now(), "100.00"));
        afterAllOn(wallet);

        assertThat(dsl.fetchCount(WALLET, WALLET.WALLET_ID.eq(wallet))).isZero();
        assertThat(TestKafka.deadLettered(WALLET_TOPIC, funding)).isFalse();
    }

    private void awaitWallet(UUID wallet) {
        await().atMost(WITHIN).until(() -> dsl.fetchExists(WALLET, WALLET.WALLET_ID.eq(wallet)));
    }

    /** Waits until every event sent before now on the key is handled. */
    private void afterAllOn(UUID key) {
        UUID last = UUID.randomUUID();
        TestKafka.send(provisionedOn(key, UUID.randomUUID(), last));
        awaitWallet(last);
    }

    private static ProducerRecord<String, String> provisionedOn(UUID key, UUID event, UUID wallet) {
        return Events.walletProvisionedOn(
                key,
                event,
                Events.now(),
                new WalletProvisioned(wallet, UUID.randomUUID(), Events.HANDLE));
    }
}
