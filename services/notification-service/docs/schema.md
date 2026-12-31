# Notification: schema

Designed in the #6 schema session (2026-11-06) from issue #12. The migration is [V1__notification.sql](../src/main/resources/db/migration/V1__notification.sql).

| Table | Holds |
|---|---|
| `notification` | Each Customer's Inbox. One row per event per recipient: `type`, the rendered `body`, `occurred_at` (the event's `ce_time`) and `read_at` (null while unread). |
| `inbox` | Processed events, keyed by `(consumer_group, event_id)` and written by the platform's `EventDispatcher`. Kept 14 days, past the topics' and DLTs' 7 days each, then purged by the service every 5 hours. (V1's comment says "a nightly job"; it predates #8 and is left as is, because Flyway checksums applied migrations, comments included.) |

Notification publishes no events, so there is no `outbox` and no publication.

The `body` is rendered from the event type's text-block template when the event is processed and stored, so a later template change never rewrites what a Customer was told. It never holds PII from FlowPay's side; a Transfer's note is the sender's own text, shown as written. `type` is checked against the M1 event types; each milestone that adds an event adds it to `ck_notification_type` in its own migration.

## Reads and writes

- **Consume an event:** in one transaction, `INSERT INTO inbox … ON CONFLICT (consumer_group, event_id) DO NOTHING`. 0 rows means it was processed: commit and stop. Otherwise `INSERT INTO notification … ON CONFLICT (source_event_id, recipient_customer_id) DO NOTHING`.
- **`GET /v1/notifications`:** `WHERE recipient_customer_id = :sub [AND id < :cursor] ORDER BY id DESC LIMIT :n`, served by `ix_notification_recipient_id`. The id is a UUIDv7, so id order is arrival order and the cursor is the last id on the page. Arrival order, not `occurred_at`: a late or replayed event's Notification shows at the top, unread, with its old time.
- **`POST /v1/notifications/{id}/read`:** `UPDATE notification SET read_at = coalesce(read_at, now()) WHERE id = :id AND recipient_customer_id = :sub`. 1 row means done, including already read (idempotent). 0 rows means it doesn't exist or isn't theirs: 404 either way.

## Constraint registry (ADR-0007)

Declared in `NotificationConstraints`; `NotificationConstraintsTest` checks that it lists every constraint in the schema.

No client input reaches these tables: Notifications come from events, and marking one read sets only `read_at`. So there are no Validation gaps.

| Constraint | Category | Fires when | Handling |
|---|---|---|---|
| `pk_inbox` | Expected | An event is redelivered | `ON CONFLICT (consumer_group, event_id) DO NOTHING`; 0 rows means skip |
| `uq_notification_source_event_recipient` | Expected | An event is handled twice past the inbox (a second consumer group, a replay) | `ON CONFLICT (source_event_id, recipient_customer_id) DO NOTHING`; 0 rows means already notified |
| `pk_notification` | Invariant breach | The app reused an id | 500, alert |
| `ck_notification_type` | Invariant breach | A type with no template, or the migration was not updated | 500, alert |

## Grants

| Table | `notification_app` |
|---|---|
| `notification` | SELECT, INSERT, UPDATE (`read_at`) |
| `inbox` | SELECT, INSERT, DELETE |

There is no `notification_debezium` role, since nothing is published. V1's comment names one; it is left as is (checksums).

## Events consumed

One listener per topic, each with its own consumer group, so a failing event's retries hold up its own topic alone:

| Listener | Topic | Consumer group |
|---|---|---|
| `KycListener` | `flowpay.kyc.application` | `notification-service.notify-kyc` |
| `WalletListener` | `flowpay.wallet.wallet` | `notification-service.notify-wallet` |
| `TransferListener` | `flowpay.wallet.transfer` | `notification-service.notify-transfer` |
| `TopUpListener` | `flowpay.payment.top-up` | `notification-service.notify-top-up` |

Other types on those topics are skipped ([ADR-0011](../../../docs/adr/0011-event-visibility-and-skipping-unhandled-types.md)). The recipient is the payload's `customerId`, and `occurred_at` is `ce_time`. An event without a valid `ce_time` goes to the DLT.

Payloads are read tolerantly: a Handle only has to be there (at most 255 characters), and any ISO currency is shown. An INR amount must have exactly two decimals, or the event goes to the DLT.

| Event | `type` | Body (one text-block template each) |
|---|---|---|
| `flowpay.kyc.KycVerified` v1 | `KYC_VERIFIED` | Identity verified, Wallet being set up |
| `flowpay.kyc.KycRejected` v1 | `KYC_REJECTED` | Could not verify, open KYC for the next step. No Rejection Reason |
| `flowpay.wallet.WalletProvisioned` v1 | `WALLET_PROVISIONED` | Wallet ready, with the Handle |

### M2 (added by [V2](../src/main/resources/db/migration/V2__m2_notification_types.sql), #33)

`type` is per Notification, not per event: `TransferCompleted` notifies two Customers with different messages. The Funding events (#35) come on `flowpay.wallet.wallet`, keyed by the Wallet; the Transfer events (#36) on `flowpay.wallet.transfer`, keyed by the Transfer, so the two may arrive in either order (no event carries a balance, so no message is wrong for it). `TransferCompleted` adds both Notifications in its one inbox transaction. A Transfer's note, when there is one, is shown to both Customers as the sender wrote it. Amounts are shown the Indian way (`₹1,50,000.00`); an unknown `FundingDeclined` reason gets the message without a reason.

| Event | Recipient (`customerId` field) | `type` | Body |
|---|---|---|---|
| `TransferCompleted` v1 | `senderCustomerId` | `TRANSFER_SENT` | ₹… sent to the recipient's Handle, with the note |
| `TransferCompleted` v1 | `recipientCustomerId` | `TRANSFER_RECEIVED` | ₹… received from the sender's Handle, with the note |
| `TransferDeclined` v1 | `senderCustomerId` | `TRANSFER_DECLINED` | ₹… to the Handle was declined, with the sender-facing reason. The recipient is never notified |
| `FundingCompleted` v1 | `customerId` | `FUNDING_COMPLETED` | ₹… added to your Wallet |
| `FundingDeclined` v1 | `customerId` | `FUNDING_DECLINED` | ₹… could not be added, with the reason |

### M3 (added by [V3](../src/main/resources/db/migration/V3__dispute_hold_notification_types.sql), #54)

The dispute hold events come on `flowpay.wallet.wallet`, keyed by the Wallet, only when money was held. Each names the top-up by its amount and the date it was opened, in India's time zone (`3 Nov 2026`), and never says who disputed it or why: the Wallet's owner isn't always the one who did. One tolerant reader serves all three.

| Event | Recipient (`customerId` field) | `type` | Body |
|---|---|---|---|
| `DisputeHoldPlaced` v1 | `customerId` | `DISPUTE_HOLD_PLACED` | The ₹… top-up of {date} was disputed with the card's bank; ₹… is held until it's resolved |
| `DisputeHoldReleased` v1 | `customerId` | `DISPUTE_HOLD_RELEASED` | The dispute is resolved; ₹… is back in the Main Balance |
| `DisputeHoldForfeited` v1 | `customerId` | `DISPUTE_HOLD_FORFEITED` | The dispute is closed; the ₹… held has gone back to the card |

### Refunds (added by [V4](../src/main/resources/db/migration/V4__top_up_refunded_notification_type.sql))

Sent once Stripe says the refund succeeded, not when it starts: until then it may still fail.

| Event | Recipient (`customerId` field) | `type` | Body |
|---|---|---|---|
| `TopUpRefunded` v1 | `customerId` | `TOP_UP_REFUNDED` | ₹… is back on the card; the bank may take a few days to show it |

## Deferred

- **Unread count**, if the client needs a badge: a partial index `(recipient_customer_id) WHERE read_at IS NULL`.
- **Retention** of old Notifications.
