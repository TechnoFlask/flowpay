package io.github.technoflask.flowpay.platform.outbox;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.jooq.Field;
import org.jooq.JSONB;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.SQLDataType;

/**
 * The {@code outbox} table in plain jOOQ rather than a service's generated classes: every
 * publishing service has the same table in its own database.
 */
final class OutboxTable {

    static final Table<Record> OUTBOX = table(name("outbox"));
    static final Field<UUID> ID = field(name("id"), SQLDataType.UUID);
    static final Field<String> AGGREGATE_TYPE = field(name("aggregate_type"), SQLDataType.CLOB);
    static final Field<UUID> AGGREGATE_ID = field(name("aggregate_id"), SQLDataType.UUID);
    static final Field<String> TYPE = field(name("type"), SQLDataType.CLOB);
    static final Field<Short> EVENT_VERSION = field(name("event_version"), SQLDataType.SMALLINT);
    static final Field<JSONB> PAYLOAD = field(name("payload"), SQLDataType.JSONB);
    static final Field<OffsetDateTime> OCCURRED_AT =
            field(name("occurred_at"), SQLDataType.TIMESTAMPWITHTIMEZONE);
    static final Field<String> TRACEPARENT = field(name("traceparent"), SQLDataType.CLOB);

    private OutboxTable() {}
}
