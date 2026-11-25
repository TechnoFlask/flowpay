-- M3 (#55): the daily reconciliation with Stripe (S-24). A run compares one day's Stripe balance
-- transactions with our Top-ups and Disputes, both ways, and writes what disagrees. It never
-- corrects anything (S-11.11): a human reads the findings and resolves them by hand. Constraint
-- categories (ADR-0007) are listed in services/payment-service/docs/schema.md.

-- One row per run of a day (S-24.6): a day is checked twice, on its first and second look
-- (S-24.4), and may be re-run by hand. Finished ⇔ the whole day was compared and its findings
-- cleared; an unfinished run crashed or is still going. The newest finished day feeds the dead
-- man's switch (S-24.7).
CREATE TABLE reconciliation_run (
    -- uuidv7 from the app (I-2).
    id              uuid        NOT NULL,
    -- The calendar day checked, in the configured zone (Asia/Kolkata, S-24.8).
    day             date        NOT NULL,
    -- FIRST: a record still moving is reported in flight. SECOND: it is a mismatch.
    look            text        NOT NULL,
    started_at      timestamptz NOT NULL,
    finished_at     timestamptz,
    -- Counts, written with finished_at.
    stripe_lines    integer,
    records_checked integer,
    open_findings   integer,

    CONSTRAINT pk_reconciliation_run PRIMARY KEY (id),
    CONSTRAINT ck_reconciliation_run_look CHECK (look IN ('FIRST', 'SECOND')),
    CONSTRAINT ck_reconciliation_run_finished CHECK (
        (finished_at IS NULL) = (stripe_lines IS NULL) AND
        (finished_at IS NULL) = (records_checked IS NULL) AND
        (finished_at IS NULL) = (open_findings IS NULL)),
    CONSTRAINT ck_reconciliation_run_counts CHECK (
        stripe_lines >= 0 AND records_checked >= 0 AND open_findings >= 0)
);

-- The dead man's switch reads the newest finished day.
CREATE INDEX ix_reconciliation_run_finished_day ON reconciliation_run (day)
    WHERE finished_at IS NOT NULL;

-- Stripe's fees for the lines a run read, per balance currency: information only, never a finding
-- (S-24.5). In the balance currency's minor units, as Stripe reports them; that currency may be
-- one FlowPay doesn't hold, so it is Stripe's lowercase code, not a ck_*_currency list.
CREATE TABLE reconciliation_fee (
    run_id          uuid        NOT NULL,
    currency        text        NOT NULL,
    amount_minor    bigint      NOT NULL,

    CONSTRAINT pk_reconciliation_fee PRIMARY KEY (run_id, currency),
    CONSTRAINT fk_reconciliation_fee_run FOREIGN KEY (run_id) REFERENCES reconciliation_run (id),
    CONSTRAINT ck_reconciliation_fee_currency CHECK (currency ~ '^[a-z]{3}$')
);

-- One row per disagreement between Stripe and us (S-24.6). The natural key makes a re-run
-- unable to duplicate one: a run inserts what it finds ON CONFLICT DO UPDATE (refreshing what it
-- says, and the run that last saw it), and at the end marks CLEARED the day's OPEN rows it didn't
-- see. CLEARED is the job's word (we and Stripe agree now); RESOLVED is a human's, with a note.
CREATE TABLE reconciliation_finding (
    day             date        NOT NULL,
    -- The id the finding is about: Stripe's pi_, re_ or dispute id. Opaque.
    reference       text        NOT NULL,
    kind            text        NOT NULL,
    -- A record still moving on the day's first look (S-24.4): reported, not yet a mismatch.
    in_flight       boolean     NOT NULL,
    -- What each side says, for the human.
    detail          text        NOT NULL,
    status          text        NOT NULL,
    found_at        timestamptz NOT NULL,
    last_run_id     uuid        NOT NULL,
    cleared_at      timestamptz,
    resolved_at     timestamptz,
    resolution      text,
    updated_at      timestamptz NOT NULL,

    CONSTRAINT pk_reconciliation_finding PRIMARY KEY (day, reference, kind),
    CONSTRAINT fk_reconciliation_finding_run
        FOREIGN KEY (last_run_id) REFERENCES reconciliation_run (id),
    CONSTRAINT ck_reconciliation_finding_reference CHECK (length(reference) BETWEEN 1 AND 255),
    CONSTRAINT ck_reconciliation_finding_kind CHECK (kind IN (
        'CHARGE_UNKNOWN', 'CHARGE_UNEXPECTED', 'CHARGE_MISSING',
        'REFUND_UNKNOWN', 'REFUND_UNEXPECTED', 'REFUND_MISSING', 'REFUND_FAILURE_UNRECORDED',
        'DISPUTE_UNKNOWN', 'DISPUTE_MISSING', 'DISPUTE_STATUS_DIFFERS',
        'AMOUNT_DIFFERS')),
    CONSTRAINT ck_reconciliation_finding_status CHECK (status IN ('OPEN', 'CLEARED', 'RESOLVED')),
    CONSTRAINT ck_reconciliation_finding_cleared CHECK ((status = 'CLEARED') = (cleared_at IS NOT NULL)),
    CONSTRAINT ck_reconciliation_finding_resolved CHECK (
        (status = 'RESOLVED') = (resolved_at IS NOT NULL) AND
        (resolved_at IS NULL) = (resolution IS NULL))
);

-- Us → Stripe (S-24.4) walks a day's Top-ups and Disputes in keyset pages.
CREATE INDEX ix_top_up_created_at ON top_up (created_at, id);
CREATE INDEX ix_dispute_opened_at ON dispute (opened_at, id);

-- GRANTs: the run is written once and finished once; a finding is refreshed and cleared by the
-- job. RESOLVED is written by a human by hand, not by payment_app.
GRANT SELECT, INSERT ON reconciliation_run, reconciliation_fee, reconciliation_finding
    TO payment_app;
GRANT UPDATE (finished_at, stripe_lines, records_checked, open_findings)
    ON reconciliation_run TO payment_app;
GRANT UPDATE (in_flight, detail, status, last_run_id, cleared_at, updated_at)
    ON reconciliation_finding TO payment_app;
