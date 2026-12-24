-- Transactional outbox (ADR-0002), relayed by Debezium's Outbox Event Router: payment-service's first
-- published events, a dispute's outcome (issue #65). Same layout as wallet-service's after its V2:
-- rows are kept, not deleted in the inserting transaction, and the app's purge
-- (flowpay.outbox.retention) deletes rows past the window. The publication carries inserts only,
-- so purges never reach Kafka.
CREATE TABLE outbox (
    id             uuid        NOT NULL,                -- ce_id
    aggregate_type text        NOT NULL,                -- topic flowpay.payment.<aggregate_type>
    aggregate_id   uuid        NOT NULL,                -- Kafka key: per-aggregate ordering
    type           text        NOT NULL,                -- ce_type
    event_version  smallint    NOT NULL,                -- ce_eventversion
    payload        jsonb       NOT NULL,                -- never PII
    occurred_at    timestamptz NOT NULL,                -- ce_time
    traceparent    text,                                -- W3C trace context; null without a trace
    -- ce_specversion. A column because Kafka Connect's InsertHeader parses a literal "1.0" into the
    -- number 1. The app never sets it.
    spec_version   text        NOT NULL DEFAULT '1.0',
    CONSTRAINT pk_outbox PRIMARY KEY (id),
    CONSTRAINT ck_outbox_event_version CHECK (event_version > 0),
    CONSTRAINT ck_outbox_spec_version CHECK (spec_version = '1.0')
);

-- The purge finds rows past the window without a scan.
CREATE INDEX ix_outbox_occurred_at ON outbox (occurred_at);

-- Debezium's heartbeat (heartbeat.action.query in infra/debezium/payment.json). WAL is per server,
-- so while the outbox is quiet the slot would retain every other database's WAL. Each heartbeat
-- deletes the previous row and inserts a new one; only the insert is published, and the connector
-- drops these records before Kafka.
CREATE TABLE debezium_heartbeat (
    beat_at timestamptz NOT NULL
);

-- Debezium creates its replication slot itself on first connect.
CREATE PUBLICATION payment_outbox FOR TABLE outbox, debezium_heartbeat WITH (publish = 'insert');

-- SELECT because the purge's DELETE ... WHERE reads columns.
GRANT SELECT, INSERT, DELETE ON outbox TO payment_app;
-- Debezium's initial snapshot reads the outbox; SELECT because DELETE reads the rows it removes.
GRANT SELECT ON outbox TO payment_debezium;
GRANT SELECT, INSERT, DELETE ON debezium_heartbeat TO payment_debezium;
