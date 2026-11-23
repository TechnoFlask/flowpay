-- M3 (#54): dispute events arrive on their own webhook endpoint and are logged in payment_event
-- like every other. Two new outcomes:
--   MISROUTED      an event ticked on the wrong endpoint in Stripe's dashboard: alerted, not handled
--   UNKNOWN_STATUS a dispute status our mapping doesn't know: alerted, not handled
-- Constraint categories (ADR-0007) are listed in services/payment-service/docs/schema.md.

ALTER TABLE payment_event DROP CONSTRAINT ck_payment_event_outcome;
ALTER TABLE payment_event ADD CONSTRAINT ck_payment_event_outcome CHECK (outcome IN (
    'SIGNALLED', 'IGNORED', 'UNKNOWN_TOP_UP', 'MISMATCH', 'LATE', 'CONTRADICTS',
    'REFUND_FAILED_LATE', 'MISROUTED', 'UNKNOWN_STATUS'));
