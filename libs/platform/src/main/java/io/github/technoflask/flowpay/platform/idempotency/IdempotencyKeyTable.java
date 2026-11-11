package io.github.technoflask.flowpay.platform.idempotency;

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
 * The {@code idempotency_key} table in plain jOOQ rather than a service's generated classes, like
 * the outbox: every service with idempotent endpoints has the same table in its own database.
 */
final class IdempotencyKeyTable {

    static final String NAME = "idempotency_key";

    static final Table<Record> IDEMPOTENCY_KEY = table(name(NAME));
    static final Field<UUID> CUSTOMER_ID = field(name("customer_id"), SQLDataType.UUID);
    static final Field<String> KEY = field(name("idempotency_key"), SQLDataType.CLOB);
    static final Field<byte[]> REQUEST_HASH = field(name("request_hash"), SQLDataType.BLOB);
    static final Field<Short> RESPONSE_STATUS =
            field(name("response_status"), SQLDataType.SMALLINT);
    static final Field<JSONB> RESPONSE_BODY = field(name("response_body"), SQLDataType.JSONB);
    static final Field<JSONB> RESPONSE_HEADERS = field(name("response_headers"), SQLDataType.JSONB);
    static final Field<OffsetDateTime> CREATED_AT =
            field(name("created_at"), SQLDataType.TIMESTAMPWITHTIMEZONE);
    static final String EXPIRES_AT_COLUMN = "expires_at";
    static final Field<OffsetDateTime> EXPIRES_AT =
            field(name(EXPIRES_AT_COLUMN), SQLDataType.TIMESTAMPWITHTIMEZONE);

    private IdempotencyKeyTable() {}
}
