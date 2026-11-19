package io.github.technoflask.flowpay.notification.inbox.usecase;

import io.github.technoflask.flowpay.notification.inbox.persistence.NotificationRepository;
import io.github.technoflask.flowpay.notification.inbox.usecase.exception.NotificationNotFoundException;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Marks one of the Customer's Notifications read. Idempotent: already read stays as it was.
 *
 * <p>Ownership is the {@code WHERE} clause, not a policy (decided in the #6 schema session): one
 * statement both checks and acts, and another Customer's Notification is answered exactly like a
 * missing one, 404 (ADR-0010).
 */
@Service
@RequiredArgsConstructor
public class MarkNotificationRead {

    private final NotificationRepository notifications;

    /**
     * @throws NotificationNotFoundException if the Customer has no such Notification
     */
    public void markRead(UUID customerId, UUID notificationId) {
        if (!notifications.markRead(notificationId, customerId)) {
            throw new NotificationNotFoundException();
        }
    }
}
