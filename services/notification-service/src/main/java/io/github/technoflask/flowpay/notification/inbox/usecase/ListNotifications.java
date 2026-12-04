package io.github.technoflask.flowpay.notification.inbox.usecase;

import io.github.technoflask.flowpay.notification.inbox.domain.Notification;
import io.github.technoflask.flowpay.notification.inbox.persistence.NotificationRepository;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** A page of the Customer's Inbox, newest first by arrival. A read-only view (ADR-0005). */
@Service
@RequiredArgsConstructor
public class ListNotifications {

    private final NotificationRepository notifications;

    /**
     * @param before the previous page's {@link Page#nextCursor()}, or {@code null} for the first
     */
    public Page list(UUID customerId, @Nullable UUID before, int limit) {
        // One extra row says whether another page follows, without a count.
        List<Notification> rows = notifications.page(customerId, before, limit + 1);
        if (rows.size() <= limit) {
            return new Page(rows, null);
        }
        List<Notification> items = rows.subList(0, limit);
        return new Page(List.copyOf(items), items.getLast().id());
    }

    /**
     * @param nextCursor the last item's ID when more follow, else {@code null}
     */
    public record Page(List<Notification> items, @Nullable UUID nextCursor) {}
}
