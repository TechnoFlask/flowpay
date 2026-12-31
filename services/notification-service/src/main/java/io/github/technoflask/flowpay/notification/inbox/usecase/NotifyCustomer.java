package io.github.technoflask.flowpay.notification.inbox.usecase;

import io.github.technoflask.flowpay.notification.inbox.domain.NewNotification;
import io.github.technoflask.flowpay.notification.inbox.persistence.NotificationRepository;
import io.github.technoflask.flowpay.notification.live.LiveEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * Adds an event's Notification to the recipient's Inbox. Runs in the event's inbox transaction, so
 * a redelivered event never reaches it; an event handled twice past the inbox (a second consumer
 * group, a replay) notifies the recipient once all the same. Their open browser tabs hear of it
 * when the transaction commits.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NotifyCustomer {

    private final NotificationRepository notifications;
    private final ApplicationEventPublisher events;

    /**
     * Logs the new Notification by IDs and type only: its body holds Handles and a sender's note.
     * The line carries the event's trace, so a Transfer's logs in Loki include this hop.
     */
    public void notify(NewNotification notification) {
        if (!notifications.insert(notification)) {
            log.debug(
                    "Event {} already notified its recipient; skipping",
                    notification.sourceEventId());
            return;
        }
        events.publishEvent(
                new LiveEvent(notification.recipientCustomerId(), notification.type().name()));
        log.info(
                "Notified Customer {} of {} (event {})",
                notification.recipientCustomerId(),
                notification.type(),
                notification.sourceEventId());
    }
}
