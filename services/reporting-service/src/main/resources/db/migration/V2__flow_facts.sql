-- Pay-in and Transfer facts (issue #67, ADR-0014): one row per FundingCompleted or
-- TransferCompleted event, holding only what a daily sum needs. Constraint categories (ADR-0007)
-- are listed in services/reporting-service/docs/schema.md.
--
-- One table for every flow: the flows have the same columns, so a new one (pay-outs) is a new code,
-- not a new table. flow is FlowFactRepository's code, written there by hand and never an ordinal:
-- FUNDING (1), TRANSFER (2).
--
-- event_id is the CloudEvents ce_id, a second guard behind the platform inbox. Not the Funding's or
-- Transfer's own id: that one points at wallet-service's rows for good, while an event id points at
-- nothing once wallet's outbox and the topic drop it, 7 days on. Event ids are random UUIDs made per
-- event, so one key serves every flow.
--
-- slot is the event's ce_time cut down to the start of its 15-minute bucket, in UTC. Every time
-- zone's offset is a whole number of 15 minutes, so the slot still gives the right calendar day in
-- any zone (IST today), while storing far less than the exact time, which with the amount would
-- match one row in wallet's tables. The day is derived when queried, never stored.
--
-- amount and currency follow ADR-0004 as wallet-service checks them: INR only for now, at most two
-- decimals. No declared precision: Postgres would round before the check ran.

CREATE TABLE flow_fact (
    event_id uuid        NOT NULL,
    flow     smallint    NOT NULL,
    slot     timestamptz NOT NULL,
    amount   numeric     NOT NULL,
    currency text        NOT NULL,
    CONSTRAINT pk_flow_fact PRIMARY KEY (event_id),
    CONSTRAINT ck_flow_fact_flow CHECK (flow IN (1, 2)),
    CONSTRAINT ck_flow_fact_slot
        CHECK (date_bin('15 minutes', slot, timestamptz '2000-01-01 00:00:00+00') = slot),
    CONSTRAINT ck_flow_fact_amount CHECK (amount > 0),
    CONSTRAINT ck_flow_fact_currency CHECK (currency IN ('INR')),
    CONSTRAINT ck_flow_fact_scale CHECK (CASE currency
        WHEN 'INR' THEN scale(amount) <= 2 ELSE false END)
);

-- The admin summary (issue #69) sums one flow over a range of days, at most 31, from a table that
-- keeps every row for good. Without this index each read scans every fact ever recorded; with it,
-- it reads only that flow's rows in the range. The cost is one more index to write per fact.
CREATE INDEX ix_flow_fact_flow_slot ON flow_fact (flow, slot);

-- Grants. A fact is written once and never changed, so reporting_app may only add and read them.
GRANT SELECT, INSERT ON flow_fact TO reporting_app;
