package io.github.technoflask.flowpay.notification.inbox.api;

import static io.github.technoflask.flowpay.notification.inbox.Events.KYC_TOPIC;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.notification.inbox.Events;
import io.github.technoflask.flowpay.notification.inbox.TestKafka;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** KYC events become Notifications. */
class KycListenerTest extends ListenerTest {

    @Test
    void aVerifiedApplicationTellsTheCustomerTheirWalletIsComing() {
        UUID customer = UUID.randomUUID();
        OffsetDateTime verifiedAt = Events.now().minusSeconds(5);
        UUID verified =
                TestKafka.send(
                        Events.kycVerified(
                                UUID.randomUUID(), UUID.randomUUID(), verifiedAt, customer));
        awaitNotifications(customer, 1);

        MvcTestResult inbox = inbox(customer);

        assertThat(inbox).hasStatusOk();
        assertThat(inbox).bodyJson().extractingPath("$.items[0].type").isEqualTo("KYC_VERIFIED");
        assertThat(inbox)
                .bodyJson()
                .extractingPath("$.items[0].body")
                .isEqualTo("Your identity is verified. We're setting up your FlowPay Wallet now.");
        assertThat(inbox).bodyJson().extractingPath("$.items[0].readAt").isNull();
        assertThat(occurredAt(customer, verified)).isEqualTo(verifiedAt.toInstant());
    }

    @Test
    void aRejectedApplicationProducesAKycRejectedNotification() {
        UUID customer = UUID.randomUUID();
        TestKafka.send(
                Events.kycRejected(UUID.randomUUID(), UUID.randomUUID(), Events.now(), customer));
        awaitNotifications(customer, 1);

        assertThat(inbox(customer))
                .bodyJson()
                .extractingPath("$.items[0].type")
                .isEqualTo("KYC_REJECTED");
    }

    /**
     * The inbox alone: the second delivery names another Customer, which {@code
     * uq_notification_source_event_recipient} would let through.
     */
    @Test
    void aRedeliveredEventIsSkippedByTheInbox() {
        UUID customer = UUID.randomUUID();
        UUID application = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        TestKafka.send(Events.kycVerified(application, event, Events.now(), customer));
        TestKafka.send(Events.kycVerified(application, event, Events.now(), UUID.randomUUID()));
        TestKafka.send(Events.kycRejected(application, UUID.randomUUID(), Events.now(), customer));
        awaitNotifications(customer, 2);

        assertThat(notificationsFrom(event)).isEqualTo(1);
    }

    @Test
    void eventTypesWithoutATemplateAreSkipped() {
        UUID customer = UUID.randomUUID();
        UUID application = UUID.randomUUID();
        UUID submitted =
                TestKafka.send(
                        Events.event(
                                KYC_TOPIC,
                                application,
                                UUID.randomUUID(),
                                "flowpay.kyc.KycApplicationSubmitted",
                                Events.now(),
                                Map.of()));
        TestKafka.send(Events.kycRejected(application, UUID.randomUUID(), Events.now(), customer));
        awaitNotifications(customer, 1);

        assertThat(notificationsFrom(submitted)).isZero();
        assertThat(TestKafka.deadLettered(KYC_TOPIC, submitted)).isFalse();
    }

    @Test
    void anEventWithoutATimeGoesToTheDltAtOnce() {
        UUID customer = UUID.randomUUID();
        UUID application = UUID.randomUUID();
        ProducerRecord<String, String> timeless =
                Events.kycVerified(application, UUID.randomUUID(), Events.now(), customer);
        timeless.headers().remove("ce_time");
        UUID poison = TestKafka.send(timeless);
        TestKafka.send(Events.kycRejected(application, UUID.randomUUID(), Events.now(), customer));
        awaitNotifications(customer, 1);

        assertPoison(KYC_TOPIC, poison);
    }

    @Test
    void anEventWithAMalformedTimeGoesToTheDltAtOnce() {
        UUID customer = UUID.randomUUID();
        UUID application = UUID.randomUUID();
        ProducerRecord<String, String> malformed =
                Events.kycVerified(application, UUID.randomUUID(), Events.now(), customer);
        malformed.headers().remove("ce_time").add("ce_time", "yesterday".getBytes());
        UUID poison = TestKafka.send(malformed);
        TestKafka.send(Events.kycRejected(application, UUID.randomUUID(), Events.now(), customer));
        awaitNotifications(customer, 1);

        assertPoison(KYC_TOPIC, poison);
    }
}
