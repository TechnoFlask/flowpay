-- A top-up's money returned to the card: the card was charged, but the Wallet couldn't take it.
ALTER TABLE notification DROP CONSTRAINT ck_notification_type;

ALTER TABLE notification ADD CONSTRAINT ck_notification_type CHECK (type IN (
    'KYC_VERIFIED', 'KYC_REJECTED', 'WALLET_PROVISIONED',
    'FUNDING_COMPLETED', 'FUNDING_DECLINED', 'TOP_UP_REFUNDED',
    'TRANSFER_SENT', 'TRANSFER_RECEIVED', 'TRANSFER_DECLINED',
    'DISPUTE_HOLD_PLACED', 'DISPUTE_HOLD_RELEASED', 'DISPUTE_HOLD_FORFEITED'));
