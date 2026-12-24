package io.github.technoflask.flowpay.notification.inbox.persistence;

import static io.github.technoflask.flowpay.notification.jooq.Tables.NOTIFICATION;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.notification.inbox.Events;
import io.github.technoflask.flowpay.notification.inbox.ServiceTest;
import io.github.technoflask.flowpay.notification.inbox.domain.NewNotification;
import io.github.technoflask.flowpay.notification.inbox.domain.NotificationType;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The second line of deduplication, behind the inbox: {@code
 * uq_notification_source_event_recipient}, an ADR-0007 Expected constraint met with {@code ON
 * CONFLICT}. It catches an event handled twice past the inbox, such as by a second consumer group
 * or a replay.
 */
class NotificationRepositoryTest extends ServiceTest {

    @Autowired private NotificationRepository notifications;
    @Autowired private DSLContext dsl;

    @Test
    void anEventNotifiesItsRecipientOnceHoweverOftenItIsHandled() {
        NewNotification notification = notification(UUID.randomUUID());

        assertThat(notifications.insert(notification)).isTrue();
        assertThat(notifications.insert(notification)).isFalse();

        assertThat(
                        dsl.fetchCount(
                                NOTIFICATION,
                                NOTIFICATION.SOURCE_EVENT_ID.eq(notification.sourceEventId())))
                .isEqualTo(1);
    }

    @Test
    void oneEventCanNotifySeveralRecipients() {
        UUID event = UUID.randomUUID();

        assertThat(notifications.insert(notification(event))).isTrue();
        assertThat(notifications.insert(notification(event))).isTrue();
    }

    /** The event's Notification to a Customer of its own. */
    private static NewNotification notification(UUID event) {
        return new NewNotification(
                UUID.randomUUID(), event, NotificationType.KYC_VERIFIED, "body", Events.now());
    }
}
