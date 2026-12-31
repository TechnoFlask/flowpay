package io.github.technoflask.flowpay.notification.inbox.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.notification.inbox.Events;
import io.github.technoflask.flowpay.notification.inbox.TestKafka;
import java.util.UUID;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;

/** payment-service's Top-up events, on their own topic. */
class TopUpListenerTest extends ListenerTest {

    /** A refund handled twice still tells the Customer once. */
    @Test
    void aRefundedTopUpTellsItsCustomerOnce() {
        UUID customer = UUID.randomUUID();
        UUID topUp = UUID.randomUUID();
        ProducerRecord<String, String> refunded =
                Events.topUpRefunded(topUp, UUID.randomUUID(), Events.now(), customer, "1500.00");
        TestKafka.send(refunded);
        TestKafka.send(refunded);
        // Same key, so the same partition: once this one is in, the replay before it was handled.
        TestKafka.send(
                Events.topUpRefunded(topUp, UUID.randomUUID(), Events.now(), customer, "250.00"));
        awaitNotifications(customer, 2);

        assertThat(inbox(customer))
                .bodyJson()
                .extractingPath("$.items[*].type")
                .asArray()
                .containsExactly("TOP_UP_REFUNDED", "TOP_UP_REFUNDED");
        assertThat(inbox(customer))
                .bodyJson()
                .extractingPath("$.items[*].body")
                .asArray()
                .containsExactly(
                        "We've returned ₹250.00 to your card. Your bank may take a few days to show"
                                + " it.",
                        "We've returned ₹1,500.00 to your card. Your bank may take a few days to"
                                + " show it.");
    }

    @Test
    void anAmountNotInItsOwnFormGoesToTheDltAtOnce() {
        UUID customer = UUID.randomUUID();
        UUID topUp = UUID.randomUUID();
        UUID poison =
                TestKafka.send(
                        Events.topUpRefunded(
                                topUp, UUID.randomUUID(), Events.now(), customer, "500.1234"));
        TestKafka.send(
                Events.topUpRefunded(topUp, UUID.randomUUID(), Events.now(), customer, "1.00"));
        awaitNotifications(customer, 1);

        assertPoison(Events.TOP_UP_TOPIC, poison);
    }
}
