-- M1 KYC schema, agreed in the #6 design session. Constraint categories (ADR-0007) are listed in
-- services/kyc-service/docs/schema.md.

-- The decision record: what was decided and when. Kept for good; only the outcome columns change
-- after submission.
CREATE TABLE kyc_application (
    -- UUIDv7, set by the app (ADR-0005: the aggregate has its identity before it is saved).
    id               uuid        NOT NULL DEFAULT uuidv7(),
    -- The Keycloak token's sub (ADR-0009).
    customer_id      uuid        NOT NULL,
    status           text        NOT NULL,
    rejection_reason text,
    -- HMAC of the PAN, for the uniqueness check among Verified applications. Never reversed.
    pan_hmac         bytea       NOT NULL,
    pan_hmac_key_id  text        NOT NULL,
    submitted_at     timestamptz NOT NULL,
    decided_at       timestamptz,
    CONSTRAINT pk_kyc_application PRIMARY KEY (id),
    CONSTRAINT ck_kyc_application_status
        CHECK (status IN ('SUBMITTED', 'VERIFIED', 'REJECTED')),
    CONSTRAINT ck_kyc_application_rejection_reason_code
        CHECK (rejection_reason IN ('PAN_INOPERATIVE', 'IDENTITY_MISMATCH', 'DUPLICATE_PAN')),
    CONSTRAINT ck_kyc_application_rejection_reason
        CHECK ((status = 'REJECTED') = (rejection_reason IS NOT NULL)),
    CONSTRAINT ck_kyc_application_decided_at
        CHECK ((status = 'SUBMITTED') = (decided_at IS NULL))
);

-- At most one open application per Customer. Also closes the count-then-insert race behind the
-- derived Review Required rule.
CREATE UNIQUE INDEX uq_kyc_application_open_customer
    ON kyc_application (customer_id) WHERE status = 'SUBMITTED';

-- A PAN is unique among Verified applications only; a violation ends the application Rejected
-- with DUPLICATE_PAN.
CREATE UNIQUE INDEX uq_kyc_application_verified_pan
    ON kyc_application (pan_hmac) WHERE status = 'VERIFIED';

-- Current application, Cooldown and the rejection count all read a Customer's latest applications.
CREATE INDEX ix_kyc_application_customer_submitted
    ON kyc_application (customer_id, submitted_at DESC);

-- Verified and Rejected are terminal. The app updates with WHERE status = 'SUBMITTED', so this
-- fires only when that guard is missing.
CREATE FUNCTION kyc_application_terminal() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION 'KYC application is in a terminal status'
        USING ERRCODE = 'restrict_violation',
              CONSTRAINT = 'trg_kyc_application_terminal',
              TABLE = 'kyc_application';
END;
$$;

CREATE TRIGGER trg_kyc_application_terminal
    BEFORE UPDATE ON kyc_application
    FOR EACH ROW
    WHEN (OLD.status <> 'SUBMITTED')
    EXECUTE FUNCTION kyc_application_terminal();

-- The evidence: the Customer's identity details. Purgeable without touching the decision record
-- (deleting the row); the purge job and its marker are deferred.
CREATE TABLE kyc_evidence (
    application_id      uuid  NOT NULL,
    -- PAN, legal name and date of birth as JSON, encrypted by the app.
    evidence_ciphertext bytea NOT NULL,
    evidence_key_id     text  NOT NULL,
    CONSTRAINT pk_kyc_evidence PRIMARY KEY (application_id),
    CONSTRAINT fk_kyc_evidence_application
        FOREIGN KEY (application_id) REFERENCES kyc_application (id)
);

-- Transactional outbox (ADR-0002), relayed by Debezium's Outbox Event Router. The app inserts and
-- deletes each row in the same transaction: Debezium reads the insert from the WAL, and the table
-- stays empty.
CREATE TABLE outbox (
    id             uuid        NOT NULL,  -- ce_id
    aggregate_type text        NOT NULL,  -- topic flowpay.kyc.<aggregate_type>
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
-- creates its replication slot itself on first connect; a slot created here would retain WAL with
-- no connector to drain it.
CREATE PUBLICATION kyc_outbox FOR TABLE outbox WITH (publish = 'insert');

-- Processed events (ADR-0002). The primary key is the deduplication: a redelivered event is a
-- duplicate key. A nightly job deletes rows older than the topics' retention.
CREATE TABLE inbox (
    consumer_group text        NOT NULL,
    event_id       uuid        NOT NULL,
    processed_at   timestamptz NOT NULL,
    CONSTRAINT pk_inbox PRIMARY KEY (consumer_group, event_id)
);

CREATE INDEX ix_inbox_processed_at ON inbox (processed_at);

-- Grants. kyc_app is DML only; columns not listed for UPDATE are immutable after insert.
GRANT SELECT, INSERT ON kyc_application TO kyc_app;
GRANT UPDATE (status, rejection_reason, decided_at) ON kyc_application TO kyc_app;
GRANT SELECT, INSERT ON kyc_evidence TO kyc_app;
-- SELECT because DELETE ... WHERE reads columns.
GRANT SELECT, INSERT, DELETE ON outbox TO kyc_app;
GRANT SELECT, INSERT, DELETE ON inbox TO kyc_app;
-- Debezium's initial snapshot reads the outbox.
GRANT SELECT ON outbox TO kyc_debezium;
