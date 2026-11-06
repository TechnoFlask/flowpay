-- M1 notification schema, agreed in the #6 design session. Constraint categories (ADR-0007) are
-- listed in services/notification-service/docs/schema.md.

-- A Customer's Inbox. Notifications are written once from an event; only read_at changes after.
CREATE TABLE notification (
    -- UUIDv7, set by the app. Time-ordered, so the Inbox pages newest first on id alone.
    id                    uuid        NOT NULL DEFAULT uuidv7(),
    -- The Keycloak token's sub (ADR-0009).
    recipient_customer_id uuid        NOT NULL,
    -- The CloudEvent id the Notification was made from.
    source_event_id       uuid        NOT NULL,
    type                  text        NOT NULL,
    -- Rendered from the event type's template when the event is processed, so a later template
    -- change never rewrites what a Customer was told. Never PII.
    body                  text        NOT NULL,
    -- The event's ce_time: when the thing the Notification is about happened.
    occurred_at           timestamptz NOT NULL,
    -- Null while unread.
    read_at               timestamptz,
    CONSTRAINT pk_notification PRIMARY KEY (id),
    CONSTRAINT ck_notification_type
        CHECK (type IN ('KYC_VERIFIED', 'KYC_REJECTED', 'WALLET_PROVISIONED')),
    -- One Notification per event per recipient, even if the event is handled twice. Later events
    -- (Transfers) notify more than one Customer, so the recipient is part of the key.
    CONSTRAINT uq_notification_source_event_recipient
        UNIQUE (source_event_id, recipient_customer_id)
);

-- GET /v1/notifications: a Customer's Notifications, newest first, cursor on id.
CREATE INDEX ix_notification_recipient_id
    ON notification (recipient_customer_id, id DESC);

-- Processed events (ADR-0002). The primary key is the deduplication: a redelivered event is a
-- duplicate key. A nightly job deletes rows older than the topics' retention.
CREATE TABLE inbox (
    consumer_group text        NOT NULL,
    event_id       uuid        NOT NULL,
    processed_at   timestamptz NOT NULL,
    CONSTRAINT pk_inbox PRIMARY KEY (consumer_group, event_id)
);

CREATE INDEX ix_inbox_processed_at ON inbox (processed_at);

-- Grants. notification_app is DML only; read_at is the only column it can update. Notification
-- publishes no events, so there is no outbox and notification_debezium gets nothing.
GRANT SELECT, INSERT ON notification TO notification_app;
GRANT UPDATE (read_at) ON notification TO notification_app;
GRANT SELECT, INSERT, DELETE ON inbox TO notification_app;
