-- M3 (#54): the Dispute, payment-service's record of a Stripe dispute against a Top-up's charge
-- (S-22.6). Its Dispute workflow inserts and moves it; a dispute that names no Top-up of ours gets
-- no row. Constraint categories (ADR-0007) are listed in services/payment-service/docs/schema.md.

-- The target of fk_dispute_top_up: a dispute's PaymentIntent and currency are its Top-up's.
ALTER TABLE top_up ADD CONSTRAINT uq_top_up_id_payment_intent_currency
    UNIQUE (id, payment_intent_id, currency);

CREATE TABLE dispute (
    -- Stripe's dispute id, also the Dispute workflow's id. Opaque: never checked by its prefix.
    id                text        NOT NULL,
    -- The charge's PaymentIntent, which found the Top-up (S-16.12).
    payment_intent_id text        NOT NULL,
    top_up_id         uuid        NOT NULL,
    -- What the Customer disputed, which may be less than the Top-up.
    amount            numeric     NOT NULL,
    currency          text        NOT NULL,
    -- Stripe's reason as sent (fraudulent, duplicate, ...), for the human the alert goes to.
    reason            text        NOT NULL,
    -- Stripe's deadline for our evidence; null when it gives none.
    evidence_due_by   timestamptz,
    -- The part of the amount the hold couldn't cover. Null until the hold has run, then a number
    -- (zero when it covered everything): how a run knows a hold exists to release (S-22.6).
    shortfall         numeric,
    status            text        NOT NULL,
    -- When Stripe opened the dispute (its own timestamp).
    opened_at         timestamptz NOT NULL,
    -- When we first recorded a closed status. A late win (LOST → WON) keeps it.
    closed_at         timestamptz,
    updated_at        timestamptz NOT NULL,

    CONSTRAINT pk_dispute PRIMARY KEY (id),
    CONSTRAINT fk_dispute_top_up FOREIGN KEY (top_up_id, payment_intent_id, currency)
        REFERENCES top_up (id, payment_intent_id, currency),
    CONSTRAINT ck_dispute_id CHECK (length(id) BETWEEN 1 AND 255),
    CONSTRAINT ck_dispute_reason CHECK (length(reason) BETWEEN 1 AND 255),
    -- Same list and scales as libs/money's Currency, like every ck_*_currency (its documented rule).
    CONSTRAINT ck_dispute_currency CHECK (currency IN ('INR')),
    CONSTRAINT ck_dispute_amount CHECK (CASE currency
        WHEN 'INR' THEN amount > 0 AND scale(amount) <= 2
        ELSE false END),
    CONSTRAINT ck_dispute_shortfall CHECK (shortfall IS NULL OR CASE currency
        WHEN 'INR' THEN shortfall >= 0 AND shortfall <= amount AND scale(shortfall) <= 2
        ELSE false END),
    CONSTRAINT ck_dispute_status CHECK (status IN ('INQUIRY', 'OPEN', 'WON', 'LOST', 'DROPPED')),
    -- Closed ⇔ a closing time.
    CONSTRAINT ck_dispute_closed CHECK (
        (status IN ('WON', 'LOST', 'DROPPED')) = (closed_at IS NOT NULL)),
    -- An inquiry is never held, and DROPPED is only reached from one.
    CONSTRAINT ck_dispute_inquiry_shortfall CHECK (
        status NOT IN ('INQUIRY', 'DROPPED') OR shortfall IS NULL)
);

-- GRANTs: the workflow's activities insert it and move it. Who, what and how much stay immutable.
GRANT SELECT, INSERT ON dispute TO payment_app;
GRANT UPDATE (status, shortfall, closed_at, updated_at) ON dispute TO payment_app;
