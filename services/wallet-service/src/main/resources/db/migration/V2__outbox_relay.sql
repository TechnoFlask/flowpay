-- Outbox relay (issue #7).

-- Supersedes V1's comment: rows are kept, not deleted in the inserting transaction. While a row
-- lasts, a connector that lost its slot or offsets republishes it from its snapshot. The app's
-- purge (flowpay.outbox.retention) deletes rows past the window, oldest first in batches; this
-- index finds them without a scan. The publication still carries inserts only, so purges never
-- reach Kafka.
CREATE INDEX ix_outbox_occurred_at ON outbox (occurred_at);

-- CloudEvents spec version, relayed as the ce_specversion header. A column because Kafka Connect's
-- InsertHeader parses a literal "1.0" into the number 1. The app never sets it.
ALTER TABLE outbox
    ADD COLUMN spec_version text NOT NULL DEFAULT '1.0',
    ADD CONSTRAINT ck_outbox_spec_version CHECK (spec_version = '1.0');

-- Debezium's heartbeat (heartbeat.action.query in infra/debezium/wallet.json). WAL is per server,
-- so while the outbox is quiet the slot would retain every other database's WAL: Debezium confirms
-- a position only after a committed change it captures. Each heartbeat deletes the previous row and
-- inserts a new one in one statement; only the insert is published, so the table holds one row.
-- The connector drops these records before Kafka.
CREATE TABLE debezium_heartbeat (
    beat_at timestamptz NOT NULL
);

ALTER PUBLICATION wallet_outbox ADD TABLE debezium_heartbeat;

-- SELECT because DELETE reads the rows it removes.
GRANT SELECT, INSERT, DELETE ON debezium_heartbeat TO wallet_debezium;
