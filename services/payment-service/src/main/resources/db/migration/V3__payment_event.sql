-- M3 (#52): every Stripe webhook we answered 200, once per event (S-16.11, S-20.8). An audit trail,
-- not a deduplication gate: duplicates are harmless downstream, and this table is written after
-- the event was handled, so a failed write only means Stripe sends it again. Constraint categories
-- (ADR-0007) are listed in services/payment-service/docs/schema.md.

CREATE TABLE payment_event (
    -- Stripe's event id (evt_...): the same event delivered twice is one row.
    id                text        NOT NULL,
    -- Stripe's type, as sent (payment_intent.succeeded, refund.updated, ...).
    type              text        NOT NULL,
    -- The PaymentIntent it names, if any; for finding every event about one payment.
    payment_intent_id text,
    -- The Top-up it was routed to, if any. Not a foreign key: an event for a Top-up we don't
    -- have is logged too.
    top_up_id         uuid,
    -- What we did with it: SIGNALLED, IGNORED, UNKNOWN_TOP_UP, MISMATCH, LATE, CONTRADICTS.
    outcome           text        NOT NULL,
    received_at       timestamptz NOT NULL,

    CONSTRAINT pk_payment_event PRIMARY KEY (id),
    CONSTRAINT ck_payment_event_id CHECK (id ~ '^evt_[A-Za-z0-9]+$'),
    CONSTRAINT ck_payment_event_outcome CHECK (outcome IN (
        'SIGNALLED', 'IGNORED', 'UNKNOWN_TOP_UP', 'MISMATCH', 'LATE', 'CONTRADICTS'))
);

-- GRANTs: written once, read for audits; never updated.
GRANT SELECT, INSERT ON payment_event TO payment_app;
