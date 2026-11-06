-- M1 Wallet schema, agreed in the #6 design session. Constraint categories (ADR-0007) are listed in
-- services/wallet-service/docs/schema.md. M1 only provisions Wallets: no money, Pots or ledger yet;
-- those milestones add their own migrations.

-- A Verified Customer's Wallet. Provisioned from KycVerified (ADR-0003); nothing changes it in M1.
CREATE TABLE wallet (
    -- UUIDv7, set by the app (ADR-0005: the aggregate has its identity before it is saved).
    id             uuid        NOT NULL DEFAULT uuidv7(),
    -- The Keycloak token's sub (ADR-0009). The Wallet is what the Customer owns; Pots and Ledger
    -- Accounts reach the Customer through it.
    customer_id    uuid        NOT NULL,
    provisioned_at timestamptz NOT NULL,
    CONSTRAINT pk_wallet PRIMARY KEY (id),
    -- One Wallet per Customer, even under concurrent delivery of KycVerified.
    CONSTRAINT uq_wallet_customer UNIQUE (customer_id)
);

-- Every Handle ever assigned, current or retired. Keeping retired Handles here makes the primary
-- key alone guarantee that a Handle is never reassigned.
CREATE TABLE handle (
    handle     text        NOT NULL,
    wallet_id  uuid        NOT NULL,
    -- Null while current. Always null in M1: changing a Handle arrives later.
    retired_at timestamptz,
    CONSTRAINT pk_handle PRIMARY KEY (handle),
    CONSTRAINT ck_handle_format CHECK (handle ~ '^[a-z0-9.]{3,32}@flowpay$'),
    CONSTRAINT fk_handle_wallet FOREIGN KEY (wallet_id) REFERENCES wallet (id)
);

-- At most one current Handle per Wallet. Also serves the current-Handle lookup by Wallet.
CREATE UNIQUE INDEX uq_handle_current_wallet
    ON handle (wallet_id) WHERE retired_at IS NULL;

-- Transactional outbox (ADR-0002), relayed by Debezium's Outbox Event Router. Same layout as
-- kyc-service's: the app inserts and deletes each row in the same transaction.
CREATE TABLE outbox (
    id             uuid        NOT NULL,  -- ce_id
    aggregate_type text        NOT NULL,  -- topic flowpay.wallet.<aggregate_type>
    aggregate_id   uuid        NOT NULL,  -- Kafka key: per-aggregate ordering
    type           text        NOT NULL,  -- ce_type
    event_version  smallint    NOT NULL,  -- ce_eventversion
    payload        jsonb       NOT NULL,  -- never PII
    occurred_at    timestamptz NOT NULL,  -- ce_time
    traceparent    text,                  -- W3C trace context; null without an active trace
    CONSTRAINT pk_outbox PRIMARY KEY (id),
    CONSTRAINT ck_outbox_event_version CHECK (event_version > 0)
);

-- Only inserts are published: the delete in the same transaction must not reach Kafka. Debezium
-- creates its replication slot itself on first connect.
CREATE PUBLICATION wallet_outbox FOR TABLE outbox WITH (publish = 'insert');

-- Processed events (ADR-0002). The primary key is the deduplication: a redelivered event is a
-- duplicate key. A nightly job deletes rows older than the topics' retention.
CREATE TABLE inbox (
    consumer_group text        NOT NULL,
    event_id       uuid        NOT NULL,
    processed_at   timestamptz NOT NULL,
    CONSTRAINT pk_inbox PRIMARY KEY (consumer_group, event_id)
);

CREATE INDEX ix_inbox_processed_at ON inbox (processed_at);

-- Grants. wallet_app is DML only. Nothing updates or deletes a Wallet or a Handle in M1, so both are
-- insert-only; changing a Handle will add UPDATE (retired_at) on handle.
GRANT SELECT, INSERT ON wallet TO wallet_app;
GRANT SELECT, INSERT ON handle TO wallet_app;
-- SELECT because DELETE ... WHERE reads columns.
GRANT SELECT, INSERT, DELETE ON outbox TO wallet_app;
GRANT SELECT, INSERT, DELETE ON inbox TO wallet_app;
-- Debezium's initial snapshot reads the outbox.
GRANT SELECT ON outbox TO wallet_debezium;
