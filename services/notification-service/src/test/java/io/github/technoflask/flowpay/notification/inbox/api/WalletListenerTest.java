package io.github.technoflask.flowpay.notification.inbox.api;

import static io.github.technoflask.flowpay.notification.inbox.Events.WALLET_TOPIC;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.notification.inbox.Events;
import io.github.technoflask.flowpay.notification.inbox.TestKafka;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** Wallet, Funding and dispute hold events become Notifications. */
class WalletListenerTest extends ListenerTest {

    @Test
    void aProvisionedWalletGivesTheCustomerTheirHandle() {
        UUID customer = UUID.randomUUID();
        OffsetDateTime provisionedAt = Events.now();
        UUID provisioned =
                TestKafka.send(
                        Events.walletProvisioned(
                                UUID.randomUUID(),
                                UUID.randomUUID(),
                                provisionedAt,
                                customer,
                                HANDLE));
        awaitNotifications(customer, 1);

        MvcTestResult inbox = inbox(customer);

        assertThat(inbox)
                .bodyJson()
                .extractingPath("$.items[0].type")
                .isEqualTo("WALLET_PROVISIONED");
        assertThat(inbox)
                .bodyJson()
                .extractingPath("$.items[0].body")
                .isEqualTo(
                        "Your Wallet is ready. Your Handle is "
                                + HANDLE
                                + ": share it to get paid.");
        assertThat(occurredAt(customer, provisioned)).isEqualTo(provisionedAt.toInstant());
    }

    /** The Handle's format is wallet-service's: a new one still notifies. */
    @Test
    void aHandleInAnUnfamiliarFormatStillNotifies() {
        UUID customer = UUID.randomUUID();
        TestKafka.send(
                Events.walletProvisioned(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        Events.now(),
                        customer,
                        "Asha_Rao-1@pay.flow"));
        awaitNotifications(customer, 1);

        assertThat(inbox(customer))
                .bodyJson()
                .extractingPath("$.items[0].body")
                .asString()
                .contains("Asha_Rao-1@pay.flow");
    }

    @ParameterizedTest
    @MethodSource("noHandles")
    void aWalletProvisionedWithoutAUsableHandleGoesToTheDltAtOnce(String handle) {
        UUID customer = UUID.randomUUID();
        UUID wallet = UUID.randomUUID();
        UUID poison =
                TestKafka.send(
                        Events.walletProvisioned(
                                wallet, UUID.randomUUID(), Events.now(), customer, handle));
        TestKafka.send(
                Events.walletProvisioned(
                        wallet, UUID.randomUUID(), Events.now(), customer, HANDLE));
        awaitNotifications(customer, 1);

        assertPoison(WALLET_TOPIC, poison);
    }

    static Stream<String> noHandles() {
        return Stream.of("", "   ", "h".repeat(256));
    }

    @Test
    void fundingEventsTellTheOwnerWhatHappenedToTheirMoney() {
        UUID customer = UUID.randomUUID();
        UUID wallet = UUID.randomUUID();
        TestKafka.send(
                Events.fundingCompleted(
                        wallet, UUID.randomUUID(), Events.now(), customer, "1500.00"));
        awaitNotifications(customer, 1);
        TestKafka.send(
                Events.fundingDeclined(
                        wallet,
                        UUID.randomUUID(),
                        Events.now(),
                        customer,
                        "250000.00",
                        "WALLET_BALANCE_CAP_EXCEEDED"));
        awaitNotifications(customer, 2);

        MvcTestResult inbox = inbox(customer);

        assertThat(inbox)
                .bodyJson()
                .extractingPath("$.items[*].type")
                .asArray()
                .containsExactly("FUNDING_DECLINED", "FUNDING_COMPLETED");
        assertThat(inbox)
                .bodyJson()
                .extractingPath("$.items[*].body")
                .asArray()
                .containsExactly(
                        "We couldn't add ₹2,50,000.00 to your Wallet: it would take your Wallet"
                                + " over its Balance Cap.",
                        "₹1,500.00 was added to your Wallet.");
    }

    /**
     * A dispute hold tells the owner which top-up it is, how much is held, and how it ended, with
     * the date in India's time zone: 18:45 UTC on 2 Nov is 3 Nov in IST.
     */
    @Test
    void disputeHoldEventsTellTheOwnerWhichTopUpAndHowItEnded() {
        UUID customer = UUID.randomUUID();
        UUID wallet = UUID.randomUUID();
        Instant openedAt = Instant.parse("2026-11-02T18:45:00Z");
        TestKafka.send(
                Events.disputeHoldPlaced(
                        wallet,
                        UUID.randomUUID(),
                        Events.now(),
                        customer,
                        "300.00",
                        "500.00",
                        openedAt));
        awaitNotifications(customer, 1);
        TestKafka.send(
                Events.disputeHoldReleased(
                        wallet,
                        UUID.randomUUID(),
                        Events.now(),
                        customer,
                        "300.00",
                        "500.00",
                        openedAt));
        awaitNotifications(customer, 2);
        TestKafka.send(
                Events.disputeHoldForfeited(
                        wallet,
                        UUID.randomUUID(),
                        Events.now(),
                        customer,
                        "300.00",
                        "500.00",
                        openedAt));
        awaitNotifications(customer, 3);

        MvcTestResult inbox = inbox(customer);

        assertThat(inbox)
                .bodyJson()
                .extractingPath("$.items[*].type")
                .asArray()
                .containsExactly(
                        "DISPUTE_HOLD_FORFEITED", "DISPUTE_HOLD_RELEASED", "DISPUTE_HOLD_PLACED");
        assertThat(inbox)
                .bodyJson()
                .extractingPath("$.items[*].body")
                .asArray()
                .containsExactly(
                        "The dispute on your ₹500.00 top-up of 3 Nov 2026 is closed. The ₹300.00 we"
                                + " held has gone back to the card.",
                        "The dispute on your ₹500.00 top-up of 3 Nov 2026 is resolved. ₹300.00 is"
                                + " back in your Main Balance.",
                        "Your ₹500.00 top-up of 3 Nov 2026 was disputed with the card's bank."
                                + " We've held ₹300.00 of your Wallet until it's resolved.");
    }

    /** No exponent, no sign, and exactly two decimals for INR (ADR-0004). */
    @ParameterizedTest
    @ValueSource(strings = {"1e3", "-1.00", "500", "500.5", "500.123", "500.1234"})
    void anInrAmountNotInItsOwnFormGoesToTheDltAtOnce(String amount) {
        UUID customer = UUID.randomUUID();
        UUID wallet = UUID.randomUUID();
        UUID poison =
                TestKafka.send(
                        Events.fundingCompleted(
                                wallet, UUID.randomUUID(), Events.now(), customer, amount));
        TestKafka.send(
                Events.fundingCompleted(wallet, UUID.randomUUID(), Events.now(), customer, "1.00"));
        awaitNotifications(customer, 1);

        assertPoison(WALLET_TOPIC, poison);
    }

    /** A hold carries two amounts; either in the wrong scale is poison. */
    @ParameterizedTest
    @CsvSource({"300.5, 500.00", "300.00, 500.5"})
    void aDisputeHoldWithEitherAmountInTheWrongScaleGoesToTheDltAtOnce(String held, String topUp) {
        UUID customer = UUID.randomUUID();
        UUID wallet = UUID.randomUUID();
        UUID poison =
                TestKafka.send(
                        Events.disputeHoldPlaced(
                                wallet,
                                UUID.randomUUID(),
                                Events.now(),
                                customer,
                                held,
                                topUp,
                                Instant.now()));
        TestKafka.send(
                Events.fundingCompleted(wallet, UUID.randomUUID(), Events.now(), customer, "1.00"));
        awaitNotifications(customer, 1);

        assertPoison(WALLET_TOPIC, poison);
    }

    /** A currency FlowPay has no symbol for is shown by its code, in whatever scale it came. */
    @ParameterizedTest
    @CsvSource({"1500, JPY", "1.500, KWD"})
    void anotherCurrencyKeepsItsOwnScale(String amount, String currency) {
        UUID customer = UUID.randomUUID();
        TestKafka.send(
                Events.fundingCompleted(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        Events.now(),
                        customer,
                        amount,
                        currency));
        awaitNotifications(customer, 1);

        assertThat(inbox(customer))
                .bodyJson()
                .extractingPath("$.items[0].body")
                .isEqualTo(amount + " " + currency + " was added to your Wallet.");
    }

    /** Unlike reporting, which sums amounts, Notification shows a zero. */
    @Test
    void aZeroAmountStillNotifies() {
        UUID customer = UUID.randomUUID();
        TestKafka.send(
                Events.fundingCompleted(
                        UUID.randomUUID(), UUID.randomUUID(), Events.now(), customer, "0.00"));
        awaitNotifications(customer, 1);

        assertThat(inbox(customer))
                .bodyJson()
                .extractingPath("$.items[0].body")
                .isEqualTo("₹0.00 was added to your Wallet.");
    }
}
