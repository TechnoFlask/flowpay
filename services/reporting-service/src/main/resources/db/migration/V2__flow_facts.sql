-- Pay-in and Transfer facts (issue #67, ADR-0014): one row per FundingCompleted or
-- TransferCompleted event, holding only what a daily sum needs. Constraint categories (ADR-0007)
-- are listed in services/reporting-service/docs/schema.md.
--
-- event_id is the CloudEvents ce_id, a second guard behind the platform inbox. Not the Funding's or
-- Transfer's own id: that one points at wallet-service's rows for good, while an event id points at
-- nothing once wallet's outbox and the topic drop it, 7 days on.
--
-- slot is the event's ce_time cut down to the start of its 15-minute bucket, in UTC. Every time
-- zone's offset is a whole number of 15 minutes, so the slot still gives the right calendar day in
-- any zone (IST today), while storing far less than the exact time, which with the amount would
-- match one row in wallet's tables. The day is derived when queried, never stored.

CREATE TABLE funding_fact (
    event_id uuid        NOT NULL,
    slot     timestamptz NOT NULL,
    amount   numeric     NOT NULL,
    currency text        NOT NULL,
    CONSTRAINT pk_funding_fact PRIMARY KEY (event_id),
    CONSTRAINT ck_funding_fact_slot
        CHECK (date_bin('15 minutes', slot, timestamptz '2000-01-01 00:00:00+00') = slot),
    CONSTRAINT ck_funding_fact_amount CHECK (amount > 0)
);

CREATE TABLE transfer_fact (
    event_id uuid        NOT NULL,
    slot     timestamptz NOT NULL,
    amount   numeric     NOT NULL,
    currency text        NOT NULL,
    CONSTRAINT pk_transfer_fact PRIMARY KEY (event_id),
    CONSTRAINT ck_transfer_fact_slot
        CHECK (date_bin('15 minutes', slot, timestamptz '2000-01-01 00:00:00+00') = slot),
    CONSTRAINT ck_transfer_fact_amount CHECK (amount > 0)
);

-- Grants. A fact is written once and never changed, so reporting_app may only add and read them.
GRANT SELECT, INSERT ON funding_fact, transfer_fact TO reporting_app;
