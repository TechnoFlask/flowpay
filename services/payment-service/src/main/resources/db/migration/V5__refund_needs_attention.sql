-- M3 (#53): REFUND_NEEDS_ATTENTION, where a refund that broke in a way nobody planned for waits for
-- an operator to retry it or settle it by hand (S-21.14). V4 is not edited: databases that applied
-- it would fail Flyway's checksum. Constraint names are unchanged, so their categories in
-- services/payment-service/docs/schema.md still apply.

ALTER TABLE top_up DROP CONSTRAINT ck_top_up_state;
ALTER TABLE top_up DROP CONSTRAINT ck_top_up_wallet_decline;
ALTER TABLE top_up DROP CONSTRAINT ck_top_up_payment_intent;

ALTER TABLE top_up
    ADD CONSTRAINT ck_top_up_state CHECK (state IN (
        'CREATED', 'REFUSED', 'FAILED', 'AWAITING_PAYMENT', 'PAID', 'FUNDED', 'CANCELLED',
        'REFUNDING', 'REFUNDED', 'REFUND_FAILED', 'REFUNDED_MANUALLY', 'DISPUTED',
        'REFUND_NEEDS_ATTENTION')),
    -- A decline reason ⇔ the Wallet said no. A held refund is one: only a declined Funding is
    -- refunded.
    ADD CONSTRAINT ck_top_up_wallet_decline CHECK (
        (state IN ('REFUSED', 'REFUNDING', 'REFUNDED', 'REFUND_FAILED', 'REFUNDED_MANUALLY',
                   'DISPUTED', 'REFUND_NEEDS_ATTENTION'))
            = (wallet_decline_reason IS NOT NULL)),
    -- A PaymentIntent exists from AWAITING_PAYMENT on, and never before (nor on a Top-up that
    -- FAILED to create one).
    ADD CONSTRAINT ck_top_up_payment_intent CHECK (
        (state IN ('AWAITING_PAYMENT', 'PAID', 'FUNDED', 'CANCELLED', 'REFUNDING', 'REFUNDED',
                   'REFUND_FAILED', 'REFUNDED_MANUALLY', 'DISPUTED', 'REFUND_NEEDS_ATTENTION'))
            = (payment_intent_id IS NOT NULL));

-- ck_top_up_refund is unchanged: nothing writes a refund id on the way into the hold, so a held
-- Top-up has none, like REFUNDING; REFUNDED_MANUALLY already may or may not have one.
