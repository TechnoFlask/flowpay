package io.github.technoflask.flowpay.platform.outbox;

import static io.github.technoflask.flowpay.platform.outbox.OutboxTable.AGGREGATE_ID;
import static io.github.technoflask.flowpay.platform.outbox.OutboxTable.AGGREGATE_TYPE;
import static io.github.technoflask.flowpay.platform.outbox.OutboxTable.EVENT_VERSION;
import static io.github.technoflask.flowpay.platform.outbox.OutboxTable.ID;
import static io.github.technoflask.flowpay.platform.outbox.OutboxTable.OCCURRED_AT;
import static io.github.technoflask.flowpay.platform.outbox.OutboxTable.OUTBOX;
import static io.github.technoflask.flowpay.platform.outbox.OutboxTable.PAYLOAD;
import static io.github.technoflask.flowpay.platform.outbox.OutboxTable.TRACEPARENT;
import static io.github.technoflask.flowpay.platform.outbox.OutboxTable.TYPE;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/**
 * Appends events to the service's {@code outbox} table (ADR-0002), in the caller's transaction.
 * Debezium's Outbox Event Router relays each row to Kafka.
 *
 * <p>Rows are kept for the retention window and then removed by the {@code outboxPurge}. While they
 * last, a connector that lost its replication slot or its offsets republishes them from its
 * snapshot; consumers' inboxes drop the duplicates. A rolled-back transaction leaves nothing to
 * relay.
 */
public class Outbox {

    private final DSLContext dsl;
    private final JsonMapper jsonMapper;
    private final Clock clock;
    private final Supplier<String> traceparent;

    /**
     * @param traceparent the current W3C {@code traceparent}, or {@code null} without an active
     *     trace
     */
    public Outbox(
            DSLContext dsl, JsonMapper jsonMapper, Clock clock, Supplier<String> traceparent) {
        this.dsl = dsl;
        this.jsonMapper = jsonMapper;
        this.clock = clock;
        this.traceparent = traceparent;
    }

    /**
     * Appends the event in the active transaction. It is published only if that transaction
     * commits.
     *
     * @return the event ID, published as {@code ce_id}
     * @throws IllegalTransactionStateException if no transaction is active: outside one, the event
     *     would be published even if the state change it announces is rolled back
     */
    public UUID append(OutboxEvent event) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalTransactionStateException(
                    "Outbox.append needs an active transaction, so the event commits or rolls"
                            + " back with the state change it announces");
        }
        UUID id = UUID.randomUUID();
        dsl.insertInto(OUTBOX)
                .set(ID, id)
                .set(AGGREGATE_TYPE, event.aggregateType())
                .set(AGGREGATE_ID, event.aggregateId())
                .set(TYPE, event.type())
                .set(EVENT_VERSION, (short) event.version())
                .set(PAYLOAD, JSONB.valueOf(jsonMapper.writeValueAsString(event.payload())))
                .set(OCCURRED_AT, OffsetDateTime.now(clock))
                .set(TRACEPARENT, traceparent.get())
                .execute();
        return id;
    }

    /** Builds a {@code traceparent} supplier from a W3C propagator's inject function. */
    static Supplier<String> traceparentFrom(Consumer<Map<String, String>> injectCurrentContext) {
        return () -> {
            Map<String, String> carrier = new HashMap<>();
            injectCurrentContext.accept(carrier);
            return carrier.get("traceparent");
        };
    }
}
