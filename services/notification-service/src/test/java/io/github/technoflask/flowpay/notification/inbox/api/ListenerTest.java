package io.github.technoflask.flowpay.notification.inbox.api;

import static io.github.technoflask.flowpay.notification.jooq.Tables.NOTIFICATION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import io.github.technoflask.flowpay.notification.inbox.ServiceTest;
import io.github.technoflask.flowpay.notification.inbox.TestKafka;
import io.github.technoflask.flowpay.platform.events.NonRetryableEventException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * What the listener tests share. Each follows a topic's events from Kafka through the platform's
 * inbox to {@code GET /v1/notifications} (issue #12). A test that checks what didn't happen ends on
 * an event that does, sent last on the same key: one partition, so once it is in, everything sent
 * before it was handled.
 */
abstract class ListenerTest extends ServiceTest {

    static final String HANDLE = "lucky.comet.04217@flowpay";

    @Autowired protected DSLContext dsl;
    @Autowired private MockMvcTester mvc;

    /** The event went to the DLT at once, not after retries, and notified nobody. */
    protected void assertPoison(String topic, UUID event) {
        assertThat(TestKafka.deadLetterCause(topic, event))
                .contains(NonRetryableEventException.class.getName());
        assertThat(notificationsFrom(event)).isZero();
    }

    protected int notificationsFrom(UUID event) {
        return dsl.fetchCount(NOTIFICATION, NOTIFICATION.SOURCE_EVENT_ID.eq(event));
    }

    /** Waits until the Customer has that many Notifications. */
    protected void awaitNotifications(UUID customer, int count) {
        await().atMost(Duration.ofSeconds(30))
                .until(
                        () ->
                                dsl.fetchCount(
                                                NOTIFICATION,
                                                NOTIFICATION.RECIPIENT_CUSTOMER_ID.eq(customer))
                                        >= count);
    }

    protected Instant occurredAt(UUID customer, UUID event) {
        return dsl.select(NOTIFICATION.OCCURRED_AT)
                .from(NOTIFICATION)
                .where(NOTIFICATION.RECIPIENT_CUSTOMER_ID.eq(customer))
                .and(NOTIFICATION.SOURCE_EVENT_ID.eq(event))
                .fetchSingle(NOTIFICATION.OCCURRED_AT)
                .toInstant();
    }

    protected MvcTestResult inbox(UUID customer) {
        return mvc.get()
                .uri("/v1/notifications")
                .with(jwt().jwt(token -> token.subject(customer.toString())))
                .exchange();
    }
}
