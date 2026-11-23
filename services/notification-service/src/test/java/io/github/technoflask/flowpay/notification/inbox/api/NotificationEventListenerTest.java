package io.github.technoflask.flowpay.notification.inbox.api;

import static io.github.technoflask.flowpay.notification.inbox.Events.KYC_TOPIC;
import static io.github.technoflask.flowpay.notification.inbox.Events.WALLET_TOPIC;
import static io.github.technoflask.flowpay.notification.jooq.Tables.NOTIFICATION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import io.github.technoflask.flowpay.notification.inbox.Events;
import io.github.technoflask.flowpay.notification.inbox.ServiceTest;
import io.github.technoflask.flowpay.platform.events.NonRetryableEventException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * Events from KYC and Wallet become Notifications in the Customer's Inbox (issue #12), from Kafka
 * through the inbox to {@code GET /v1/notifications}.
 */
class NotificationEventListenerTest extends ServiceTest {

    private static final String HANDLE = "lucky.comet.04217@flowpay";

    @Autowired private DSLContext dsl;
    @Autowired private MockMvcTester mvc;

    @Test
    void onboardingProducesTheExpectedNotifications() {
        UUID customer = UUID.randomUUID();
        OffsetDateTime verifiedAt = Events.now().minusSeconds(5);
        OffsetDateTime provisionedAt = Events.now();
        UUID verified =
                Events.send(
                        Events.kycVerified(
                                UUID.randomUUID(), UUID.randomUUID(), verifiedAt, customer));
        awaitNotifications(customer, 1);
        UUID provisioned =
                Events.send(
                        Events.walletProvisioned(
                                UUID.randomUUID(),
                                UUID.randomUUID(),
                                provisionedAt,
                                customer,
                                HANDLE));
        awaitNotifications(customer, 2);

        MvcTestResult inbox = inbox(customer);

        assertThat(inbox).hasStatusOk();
        assertThat(inbox)
                .bodyJson()
                .extractingPath("$.items[*].type")
                .asArray()
                .containsExactly("WALLET_PROVISIONED", "KYC_VERIFIED");
        assertThat(inbox)
                .bodyJson()
                .extractingPath("$.items[*].body")
                .asArray()
                .containsExactly(
                        "Your Wallet is ready. Your Handle is "
                                + HANDLE
                                + ": share it to get paid.",
                        "Your identity is verified. We're setting up your FlowPay Wallet now.");
        assertThat(inbox)
                .bodyJson()
                .extractingPath("$.items[*].readAt")
                .asArray()
                .containsExactly(null, null);
        assertThat(occurredAt(customer, provisioned)).isEqualTo(provisionedAt.toInstant());
        assertThat(occurredAt(customer, verified)).isEqualTo(verifiedAt.toInstant());
    }

    @Test
    void aRejectedApplicationProducesAKycRejectedNotification() {
        UUID customer = UUID.randomUUID();
        Events.send(
                Events.kycRejected(UUID.randomUUID(), UUID.randomUUID(), Events.now(), customer));
        awaitNotifications(customer, 1);

        assertThat(inbox(customer))
                .bodyJson()
                .extractingPath("$.items[0].type")
                .isEqualTo("KYC_REJECTED");
    }

    @Test
    void aRedeliveredEventDoesNotCreateADuplicateNotification() {
        UUID customer = UUID.randomUUID();
        UUID application = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        OffsetDateTime time = Events.now();
        Events.send(Events.kycVerified(application, event, time, customer));
        Events.send(Events.kycVerified(application, event, time, customer));
        // Same key, so same partition: once this one is in, both deliveries above were handled.
        Events.send(Events.kycRejected(application, UUID.randomUUID(), Events.now(), customer));
        awaitNotifications(customer, 2);

        assertThat(dsl.fetchCount(NOTIFICATION, NOTIFICATION.SOURCE_EVENT_ID.eq(event)))
                .isEqualTo(1);
    }

    @Test
    void eventTypesWithoutATemplateAreSkipped() {
        UUID customer = UUID.randomUUID();
        UUID application = UUID.randomUUID();
        UUID submitted =
                Events.send(
                        Events.event(
                                KYC_TOPIC,
                                application,
                                UUID.randomUUID(),
                                "flowpay.kyc.KycApplicationSubmitted",
                                Events.now(),
                                "{}"));
        Events.send(Events.kycRejected(application, UUID.randomUUID(), Events.now(), customer));
        awaitNotifications(customer, 1);

        assertThat(dsl.fetchCount(NOTIFICATION, NOTIFICATION.SOURCE_EVENT_ID.eq(submitted)))
                .isZero();
        assertThat(Events.deadLetter(KYC_TOPIC, submitted)).isEmpty();
    }

    @Test
    void anEventWithoutATimeGoesToTheDltAtOnce() {
        UUID customer = UUID.randomUUID();
        UUID application = UUID.randomUUID();
        ProducerRecord<String, String> timeless =
                Events.kycVerified(application, UUID.randomUUID(), Events.now(), customer);
        timeless.headers().remove("ce_time");
        UUID poison = Events.send(timeless);
        Events.send(Events.kycRejected(application, UUID.randomUUID(), Events.now(), customer));
        awaitNotifications(customer, 1);

        assertDeadLettered(KYC_TOPIC, poison);
    }

    @Test
    void anEventWithAMalformedTimeGoesToTheDltAtOnce() {
        UUID customer = UUID.randomUUID();
        UUID application = UUID.randomUUID();
        ProducerRecord<String, String> malformed =
                Events.kycVerified(application, UUID.randomUUID(), Events.now(), customer);
        malformed.headers().remove("ce_time").add("ce_time", "yesterday".getBytes());
        UUID poison = Events.send(malformed);
        Events.send(Events.kycRejected(application, UUID.randomUUID(), Events.now(), customer));
        awaitNotifications(customer, 1);

        assertDeadLettered(KYC_TOPIC, poison);
    }

    @Test
    void aWalletProvisionedWithAMalformedHandleGoesToTheDltAtOnce() {
        UUID customer = UUID.randomUUID();
        UUID wallet = UUID.randomUUID();
        UUID poison =
                Events.send(
                        Events.walletProvisioned(
                                wallet, UUID.randomUUID(), Events.now(), customer, "Not A Handle"));
        Events.send(
                Events.walletProvisioned(
                        wallet, UUID.randomUUID(), Events.now(), customer, HANDLE));
        awaitNotifications(customer, 1);

        assertDeadLettered(WALLET_TOPIC, poison);
    }

    @Test
    void fundingEventsTellTheOwnerWhatHappenedToTheirMoney() {
        UUID customer = UUID.randomUUID();
        UUID wallet = UUID.randomUUID();
        Events.send(
                Events.fundingCompleted(
                        wallet, UUID.randomUUID(), Events.now(), customer, "1500.00"));
        awaitNotifications(customer, 1);
        Events.send(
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
        java.time.Instant openedAt = java.time.Instant.parse("2026-11-02T18:45:00Z");
        Events.send(
                Events.disputeHoldPlaced(
                        wallet,
                        UUID.randomUUID(),
                        Events.now(),
                        customer,
                        "300.00",
                        "500.00",
                        openedAt));
        awaitNotifications(customer, 1);
        Events.send(
                Events.disputeHoldReleased(
                        wallet,
                        UUID.randomUUID(),
                        Events.now(),
                        customer,
                        "300.00",
                        "500.00",
                        openedAt));
        awaitNotifications(customer, 2);
        Events.send(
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

    /**
     * One Completed Transfer tells both Customers, each from their side, with the note; one handled
     * twice still tells each once. A Declined one tells only its sender.
     */
    @Test
    void transferEventsTellTheSenderAndOnlyACompletedOneTellsTheRecipient() {
        UUID sender = UUID.randomUUID();
        UUID recipient = UUID.randomUUID();
        String senderHandle = "brave.otter.00001@flowpay";
        String recipientHandle = "quiet.lake.00002@flowpay";
        UUID transfer = UUID.randomUUID();
        ProducerRecord<String, String> completed =
                Events.transferCompleted(
                        transfer,
                        UUID.randomUUID(),
                        Events.now(),
                        sender,
                        senderHandle,
                        recipient,
                        recipientHandle,
                        "1500.00",
                        "dinner 🍕");
        UUID completedEvent = Events.send(completed);
        Events.send(completed);
        // Same key, so the same partition: once this one is in, the replay before it was handled.
        Events.send(
                Events.transferDeclined(
                        transfer,
                        UUID.randomUUID(),
                        Events.now(),
                        sender,
                        recipientHandle,
                        "250.00",
                        "WALLET_RECIPIENT_CANNOT_RECEIVE"));
        awaitNotifications(sender, 2);

        assertThat(dsl.fetchCount(NOTIFICATION, NOTIFICATION.SOURCE_EVENT_ID.eq(completedEvent)))
                .isEqualTo(2);
        MvcTestResult senderInbox = inbox(sender);
        assertThat(senderInbox)
                .bodyJson()
                .extractingPath("$.items[*].type")
                .asArray()
                .containsExactly("TRANSFER_DECLINED", "TRANSFER_SENT");
        assertThat(senderInbox)
                .bodyJson()
                .extractingPath("$.items[*].body")
                .asArray()
                .containsExactly(
                        "We couldn't send ₹250.00 to quiet.lake.00002@flowpay: the recipient"
                                + " can't receive it.",
                        "You sent ₹1,500.00 to quiet.lake.00002@flowpay. Note: \"dinner 🍕\"");

        MvcTestResult recipientInbox = inbox(recipient);
        assertThat(recipientInbox)
                .bodyJson()
                .extractingPath("$.items[*].type")
                .asArray()
                .containsExactly("TRANSFER_RECEIVED");
        assertThat(recipientInbox)
                .bodyJson()
                .extractingPath("$.items[*].body")
                .asArray()
                .containsExactly(
                        "brave.otter.00001@flowpay sent you ₹1,500.00. Note: \"dinner 🍕\"");
    }

    /** Without a note there is no note line; an unknown reason gets the message without one. */
    @Test
    void aTransferWithoutANoteAndAnUnknownReasonStillReadWell() {
        UUID sender = UUID.randomUUID();
        UUID recipient = UUID.randomUUID();
        Events.send(
                Events.transferCompleted(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        Events.now(),
                        sender,
                        "brave.otter.00001@flowpay",
                        recipient,
                        "quiet.lake.00002@flowpay",
                        "1.00",
                        null));
        awaitNotifications(recipient, 1);
        Events.send(
                Events.transferDeclined(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        Events.now(),
                        sender,
                        "quiet.lake.00002@flowpay",
                        "2.00",
                        "WALLET_SOMETHING_NEW"));
        awaitNotifications(sender, 2);

        assertThat(inbox(sender))
                .bodyJson()
                .extractingPath("$.items[*].body")
                .asArray()
                .containsExactly(
                        "We couldn't send ₹2.00 to quiet.lake.00002@flowpay.",
                        "You sent ₹1.00 to quiet.lake.00002@flowpay.");
    }

    @Test
    void aFundingWithAMalformedAmountGoesToTheDltAtOnce() {
        UUID customer = UUID.randomUUID();
        UUID wallet = UUID.randomUUID();
        UUID poison =
                Events.send(
                        Events.fundingCompleted(
                                wallet, UUID.randomUUID(), Events.now(), customer, "1e3"));
        Events.send(
                Events.fundingCompleted(wallet, UUID.randomUUID(), Events.now(), customer, "1.00"));
        awaitNotifications(customer, 1);

        assertDeadLettered(WALLET_TOPIC, poison);
    }

    private void assertDeadLettered(String topic, UUID event) {
        ConsumerRecord<String, String> deadLetter = Events.deadLetter(topic, event).orElseThrow();
        assertThat(Events.header(deadLetter, "kafka_dlt-exception-cause-fqcn"))
                .contains(NonRetryableEventException.class.getName());
        assertThat(dsl.fetchCount(NOTIFICATION, NOTIFICATION.SOURCE_EVENT_ID.eq(event))).isZero();
    }

    private void awaitNotifications(UUID customer, int count) {
        await().atMost(Duration.ofSeconds(30))
                .until(
                        () ->
                                dsl.fetchCount(
                                                NOTIFICATION,
                                                NOTIFICATION.RECIPIENT_CUSTOMER_ID.eq(customer))
                                        >= count);
    }

    private java.time.Instant occurredAt(UUID customer, UUID event) {
        return dsl.select(NOTIFICATION.OCCURRED_AT)
                .from(NOTIFICATION)
                .where(NOTIFICATION.RECIPIENT_CUSTOMER_ID.eq(customer))
                .and(NOTIFICATION.SOURCE_EVENT_ID.eq(event))
                .fetchSingle(NOTIFICATION.OCCURRED_AT)
                .toInstant();
    }

    private MvcTestResult inbox(UUID customer) {
        return mvc.get()
                .uri("/v1/notifications")
                .with(jwt().jwt(token -> token.subject(customer.toString())))
                .exchange();
    }
}
