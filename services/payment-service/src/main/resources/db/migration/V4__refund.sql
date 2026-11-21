-- M3 (#53): the refund when the card was charged but the Wallet declined the Funding. New states,
-- the decline reason widened from Refused to every state where the Wallet said no, and the Stripe
-- Refund's id. Constraint categories (ADR-0007) are listed in services/payment-service/docs/schema.md.

-- wallet-service's decline code, kept whenever the Wallet said no: before the charge (REFUSED) or
-- after it (the refund states).
ALTER TABLE top_up RENAME COLUMN refusal_reason TO wallet_decline_reason;
ALTER TABLE top_up RENAME CONSTRAINT ck_top_up_refusal_reason TO ck_top_up_wallet_decline_reason;
ALTER TABLE top_up DROP CONSTRAINT ck_top_up_refusal;

-- Stripe's Refund id (re_...), recorded with the refund's outcome. Not unique: one Top-up has one
-- PaymentIntent, and a refund names its PaymentIntent, so a second Top-up can't claim it.
ALTER TABLE top_up ADD COLUMN refund_id text;

ALTER TABLE top_up DROP CONSTRAINT ck_top_up_state;
ALTER TABLE top_up DROP CONSTRAINT ck_top_up_payment_intent;

ALTER TABLE top_up
    ADD CONSTRAINT ck_top_up_state CHECK (state IN (
        'CREATED', 'REFUSED', 'FAILED', 'AWAITING_PAYMENT', 'PAID', 'FUNDED', 'CANCELLED',
        'REFUNDING', 'REFUNDED', 'REFUND_FAILED', 'REFUNDED_MANUALLY', 'DISPUTED')),
    -- A decline reason ⇔ the Wallet said no.
    ADD CONSTRAINT ck_top_up_wallet_decline CHECK (
        (state IN ('REFUSED', 'REFUNDING', 'REFUNDED', 'REFUND_FAILED', 'REFUNDED_MANUALLY',
                   'DISPUTED'))
            = (wallet_decline_reason IS NOT NULL)),
    -- A PaymentIntent exists from AWAITING_PAYMENT on, and never before (nor on a Top-up that
    -- FAILED to create one).
    ADD CONSTRAINT ck_top_up_payment_intent CHECK (
        (state IN ('AWAITING_PAYMENT', 'PAID', 'FUNDED', 'CANCELLED', 'REFUNDING', 'REFUNDED',
                   'REFUND_FAILED', 'REFUNDED_MANUALLY', 'DISPUTED'))
            = (payment_intent_id IS NOT NULL)),
    -- REFUNDED names its refund. REFUND_FAILED may not: Stripe can refuse to create one. Nothing
    -- before the refund's outcome carries one.
    ADD CONSTRAINT ck_top_up_refund CHECK (CASE
        WHEN state = 'REFUNDED' THEN refund_id IS NOT NULL
        WHEN state IN ('REFUND_FAILED', 'REFUNDED_MANUALLY') THEN true
        ELSE refund_id IS NULL END),
    ADD CONSTRAINT ck_top_up_refund_id CHECK (refund_id ~ '^re_[A-Za-z0-9]+$');

-- A column's grant follows its rename; the refund id is written by a transition.
GRANT UPDATE (refund_id) ON top_up TO payment_app;

-- A refund.failed for a Top-up whose workflow had closed REFUNDED: the webhook records the failure
-- itself (S-21.10).
ALTER TABLE payment_event DROP CONSTRAINT ck_payment_event_outcome;
ALTER TABLE payment_event ADD CONSTRAINT ck_payment_event_outcome CHECK (outcome IN (
    'SIGNALLED', 'IGNORED', 'UNKNOWN_TOP_UP', 'MISMATCH', 'LATE', 'CONTRADICTS',
    'REFUND_FAILED_LATE'));
