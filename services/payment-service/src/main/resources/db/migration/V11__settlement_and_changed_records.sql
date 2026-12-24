-- Four changes to payment-service's records. Constraint categories (ADR-0007) are listed in
-- services/payment-service/docs/schema.md.

-- 1. A manual settlement means money was sent outside FlowPay: who recorded it (the operator's id,
-- from their token) and the payment's own reference, such as the bank transfer's.
ALTER TABLE top_up
    ADD COLUMN settled_by           uuid,
    ADD COLUMN settlement_reference text;

ALTER TABLE top_up
    -- Both, exactly when it was paid back by hand. NOT VALID: a Top-up settled before the columns
    -- existed has neither, and nobody can say now who settled it. Every new write is checked.
    ADD CONSTRAINT ck_top_up_settlement CHECK (
        (state = 'REFUNDED_MANUALLY') = (settled_by IS NOT NULL)
        AND (state = 'REFUNDED_MANUALLY') = (settlement_reference IS NOT NULL)) NOT VALID,
    ADD CONSTRAINT ck_top_up_settlement_reference CHECK (
        length(settlement_reference) BETWEEN 1 AND 100
        AND settlement_reference = btrim(settlement_reference));

GRANT UPDATE (settled_by, settlement_reference) ON top_up TO payment_app;

-- 2. The reconciliation checks the records created or changed in a day, not only the created ones.
CREATE INDEX ix_top_up_updated_at ON top_up (updated_at);
CREATE INDEX ix_dispute_updated_at ON dispute (updated_at);

-- 3. A new kind of finding: a Top-up still PAID, so its card is charged and its Wallet isn't funded.
ALTER TABLE reconciliation_finding DROP CONSTRAINT ck_reconciliation_finding_kind;
ALTER TABLE reconciliation_finding ADD CONSTRAINT ck_reconciliation_finding_kind CHECK (kind IN (
    'CHARGE_UNKNOWN', 'CHARGE_UNEXPECTED', 'CHARGE_MISSING', 'CHARGE_NOT_FUNDED',
    'REFUND_UNKNOWN', 'REFUND_UNEXPECTED', 'REFUND_MISSING', 'REFUND_FAILURE_UNRECORDED',
    'DISPUTE_UNKNOWN', 'DISPUTE_MISSING', 'DISPUTE_STATUS_DIFFERS',
    'AMOUNT_DIFFERS'));

-- 4. A new outcome in the event log:
--   UNREADABLE  an event of a type we handle that carries some other object: alerted, not handled
ALTER TABLE payment_event DROP CONSTRAINT ck_payment_event_outcome;
ALTER TABLE payment_event ADD CONSTRAINT ck_payment_event_outcome CHECK (outcome IN (
    'SIGNALLED', 'IGNORED', 'UNKNOWN_TOP_UP', 'MISMATCH', 'LATE', 'CONTRADICTS',
    'REFUND_FAILED_LATE', 'MISROUTED', 'UNKNOWN_STATUS', 'UNREADABLE'));
