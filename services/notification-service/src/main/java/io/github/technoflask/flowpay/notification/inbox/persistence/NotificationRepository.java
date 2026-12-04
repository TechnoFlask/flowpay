package io.github.technoflask.flowpay.notification.inbox.persistence;

import static io.github.technoflask.flowpay.notification.jooq.Tables.NOTIFICATION;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.currentOffsetDateTime;
import static org.jooq.impl.DSL.noCondition;

import io.github.technoflask.flowpay.notification.inbox.domain.NewNotification;
import io.github.technoflask.flowpay.notification.inbox.domain.Notification;
import io.github.technoflask.flowpay.notification.inbox.domain.NotificationType;
import io.github.technoflask.flowpay.notification.jooq.Keys;
import io.github.technoflask.flowpay.platform.ids.UuidV7;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;

/**
 * The {@code notification} table: every Customer's Inbox. Its constraints (ADR-0007) are registered
 * in {@code NotificationConstraints}:
 *
 * <ul>
 *   <li>{@code uq_notification_source_event_recipient} is Expected and never raised: {@link
 *       #insert} conflicts on it by name and does nothing.
 *   <li>{@code pk_notification} and {@code ck_notification_type} are Invariant breaches, left to
 *       raise: the app sets a fresh UUIDv7 ID (as V1 says), and every {@link NotificationType} is
 *       in the check.
 * </ul>
 *
 * <p>Every read and write of a Customer's Notifications is scoped to their Customer ID, so another
 * Customer's Notification is never reached, only missed (ADR-0010).
 */
@Repository
@RequiredArgsConstructor
public class NotificationRepository {

    private final DSLContext dsl;

    /**
     * Adds the Notification, unless its event already notified the recipient.
     *
     * @return {@code false} if the recipient already has a Notification from the event
     */
    public boolean insert(NewNotification notification) {
        return dsl.insertInto(NOTIFICATION)
                        // Set by the app (V1, ADR-0005); the column default is only a fallback.
                        .set(NOTIFICATION.ID, UuidV7.generate())
                        .set(NOTIFICATION.RECIPIENT_CUSTOMER_ID, notification.recipientCustomerId())
                        .set(NOTIFICATION.SOURCE_EVENT_ID, notification.sourceEventId())
                        .set(NOTIFICATION.TYPE, notification.type().name())
                        .set(NOTIFICATION.BODY, notification.body())
                        .set(NOTIFICATION.OCCURRED_AT, notification.occurredAt())
                        // Named, so no other constraint's violation is swallowed.
                        .onConflictOnConstraint(Keys.UQ_NOTIFICATION_SOURCE_EVENT_RECIPIENT)
                        .doNothing()
                        .execute()
                == 1;
    }

    /**
     * The Customer's Notifications older than the cursor, newest first, served by {@code
     * ix_notification_recipient_id}. Newest is the last to arrive, by ID, not the latest event: a
     * late one shows at the top, unread, with its old time.
     *
     * @param before the cursor: a Notification ID, or {@code null} for the newest
     */
    public List<Notification> page(UUID recipientCustomerId, @Nullable UUID before, int limit) {
        Condition older = before == null ? noCondition() : NOTIFICATION.ID.lt(before);
        return dsl.select(
                        NOTIFICATION.ID,
                        NOTIFICATION.TYPE,
                        NOTIFICATION.BODY,
                        NOTIFICATION.OCCURRED_AT,
                        NOTIFICATION.READ_AT)
                .from(NOTIFICATION)
                .where(NOTIFICATION.RECIPIENT_CUSTOMER_ID.eq(recipientCustomerId))
                .and(older)
                .orderBy(NOTIFICATION.ID.desc())
                .limit(limit)
                .fetch(
                        row ->
                                new Notification(
                                        row.value1(),
                                        NotificationType.valueOf(row.value2()),
                                        row.value3(),
                                        row.value4(),
                                        row.value5()));
    }

    /**
     * Marks the Customer's Notification read; already read stays as it was.
     *
     * @return {@code false} if the Customer has no such Notification: it does not exist, or it is
     *     someone else's
     */
    public boolean markRead(UUID id, UUID recipientCustomerId) {
        return dsl.update(NOTIFICATION)
                        .set(
                                NOTIFICATION.READ_AT,
                                coalesce(NOTIFICATION.READ_AT, currentOffsetDateTime()))
                        .where(NOTIFICATION.ID.eq(id))
                        .and(NOTIFICATION.RECIPIENT_CUSTOMER_ID.eq(recipientCustomerId))
                        .execute()
                == 1;
    }
}
