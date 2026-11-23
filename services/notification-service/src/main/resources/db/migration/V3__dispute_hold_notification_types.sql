-- M3 (#54) Notification types: a dispute holding back a top-up's money, and its outcome. Agreed in
-- the #54 design session. Sent only when money was held; a hold of nothing has no event.
ALTER TABLE notification DROP CONSTRAINT ck_notification_type;

ALTER TABLE notification ADD CONSTRAINT ck_notification_type CHECK (type IN (
    'KYC_VERIFIED', 'KYC_REJECTED', 'WALLET_PROVISIONED',
    'FUNDING_COMPLETED', 'FUNDING_DECLINED',
    'TRANSFER_SENT', 'TRANSFER_RECEIVED', 'TRANSFER_DECLINED',
    'DISPUTE_HOLD_PLACED', 'DISPUTE_HOLD_RELEASED', 'DISPUTE_HOLD_FORFEITED'));
