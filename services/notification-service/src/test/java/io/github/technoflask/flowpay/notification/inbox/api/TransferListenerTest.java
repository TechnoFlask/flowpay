package io.github.technoflask.flowpay.notification.inbox.api;

import static io.github.technoflask.flowpay.notification.inbox.Events.TRANSFER_TOPIC;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.notification.inbox.Events;
import io.github.technoflask.flowpay.notification.inbox.TestKafka;
import java.util.UUID;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** Transfer events become Notifications. */
class TransferListenerTest extends ListenerTest {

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
        UUID completedEvent = TestKafka.send(completed);
        TestKafka.send(completed);
        // Same key, so the same partition: once this one is in, the replay before it was handled.
        TestKafka.send(
                Events.transferDeclined(
                        transfer,
                        UUID.randomUUID(),
                        Events.now(),
                        sender,
                        recipientHandle,
                        "250.00",
                        "WALLET_RECIPIENT_CANNOT_RECEIVE"));
        awaitNotifications(sender, 2);

        assertThat(notificationsFrom(completedEvent)).isEqualTo(2);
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
        TestKafka.send(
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
        TestKafka.send(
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

    /** One bad amount and neither Customer is told: the two Notifications come together. */
    @Test
    void aTransferWithAnInrAmountInTheWrongScaleGoesToTheDltAtOnce() {
        UUID sender = UUID.randomUUID();
        UUID transfer = UUID.randomUUID();
        UUID poison =
                TestKafka.send(
                        Events.transferCompleted(
                                transfer,
                                UUID.randomUUID(),
                                Events.now(),
                                sender,
                                HANDLE,
                                UUID.randomUUID(),
                                "quiet.lake.00002@flowpay",
                                "500.5",
                                null));
        TestKafka.send(
                Events.transferDeclined(
                        transfer,
                        UUID.randomUUID(),
                        Events.now(),
                        sender,
                        "quiet.lake.00002@flowpay",
                        "1.00",
                        "WALLET_SENDER_NOT_OPEN"));
        awaitNotifications(sender, 1);

        assertPoison(TRANSFER_TOPIC, poison);
    }
}
