package io.github.technoflask.flowpay.platform.events;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.SQLDataType;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The service's {@code inbox} table (ADR-0002): the events each consumer group has processed. The
 * row commits with the handler's side effects, so a redelivered event is seen as processed exactly
 * when its side effects are there.
 *
 * <p>Keyed by {@code (consumer_group, event_id)}: a handler's identity is its consumer group, so
 * two groups consuming one event each record their own row. {@code pk_inbox} is an ADR-0007
 * Expected constraint and never raised: the insert uses {@code ON CONFLICT DO NOTHING} on it.
 *
 * <p>{@link EventDispatcher} uses it; handlers do not call it themselves.
 */
@RequiredArgsConstructor
public class Inbox {

    private static final Table<Record> INBOX = table(name("inbox"));
    private static final Field<String> CONSUMER_GROUP =
            field(name("consumer_group"), SQLDataType.CLOB);
    private static final Field<UUID> EVENT_ID = field(name("event_id"), SQLDataType.UUID);
    private static final Field<OffsetDateTime> PROCESSED_AT =
            field(name("processed_at"), SQLDataType.TIMESTAMPWITHTIMEZONE);

    private final DSLContext dsl;
    private final Clock clock;
    private final DatabaseOutage databaseOutage;

    /**
     * Records the event as processed by the group, in the active transaction. A concurrent delivery
     * of the same event waits on the row until this transaction ends, then sees it.
     *
     * @return {@code true} if this is the group's first delivery; {@code false} for a duplicate
     * @throws IllegalTransactionStateException if no transaction is active: outside one, the row
     *     would commit even if the side effects roll back, and the event would be lost
     */
    public boolean recordFirstDelivery(String consumerGroup, UUID eventId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalTransactionStateException(
                    "Inbox.recordFirstDelivery needs an active transaction, so the inbox row"
                            + " commits or rolls back with the handler's side effects");
        }
        int inserted =
                dsl.insertInto(INBOX)
                        .set(CONSUMER_GROUP, consumerGroup)
                        .set(EVENT_ID, eventId)
                        .set(PROCESSED_AT, OffsetDateTime.now(clock))
                        .onConflict(CONSUMER_GROUP, EVENT_ID)
                        .doNothing()
                        .execute();
        // The first event to get this far after an outage is what ends it.
        databaseOutage.answered();
        return inserted == 1;
    }
}
