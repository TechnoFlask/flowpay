-- M2 Notification types, agreed in the #33 design session.
--
-- One type per Notification, not per event: TransferCompleted notifies two Customers with different
-- messages ("you sent" / "you received"), so it yields TRANSFER_SENT and TRANSFER_RECEIVED.
-- TransferDeclined notifies only the sender, with the sender-facing reason; the recipient is never
-- told about a declined incoming Transfer.
ALTER TABLE notification DROP CONSTRAINT ck_notification_type;

ALTER TABLE notification ADD CONSTRAINT ck_notification_type CHECK (type IN (
    'KYC_VERIFIED', 'KYC_REJECTED', 'WALLET_PROVISIONED',
    'FUNDING_COMPLETED', 'FUNDING_DECLINED',
    'TRANSFER_SENT', 'TRANSFER_RECEIVED', 'TRANSFER_DECLINED'));
