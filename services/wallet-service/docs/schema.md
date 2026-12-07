# Wallet: M1 schema

Designed in the #6 schema session (2026-11-06) from issue #11. The migration is [V1__wallet.sql](../src/main/resources/db/migration/V1__wallet.sql).

M1 only provisions Wallets. Money, Pots, Limits and the ledger arrive in later milestones, each with its own migration. `customer_id` stays on `wallet` alone. (This section first said the ledger would hang off `wallet` via `wallet.ledger_account_id`; the #33 session chose the reverse, see [M2](#m2-ledger-funding-transfers-limits).)

| Table | Holds |
|---|---|
| `wallet` | One row per Verified Customer: `customer_id` (the token's `sub`) and `provisioned_at`. No PII. |
| `handle` | Every Handle ever assigned. The current one has `retired_at` null. Retired Handles stay, so the primary key alone stops reassignment. |
| `outbox` | Events (ADR-0002), kept 7 days so a connector that lost its slot or offsets can republish them from its snapshot, then purged by the service. Payloads never carry PII. |
| `inbox` | Processed events, keyed by `(consumer_group, event_id)` and written by the platform's `EventDispatcher`. Kept 14 days, past the topics' and DLTs' 7 days each, then purged by the service every 5 hours. (V1's comment says "a nightly job"; it predates #8 and is left as is, because Flyway checksums applied migrations, comments included.) |
| `debezium_heartbeat` | Debezium's heartbeat: one row, replaced every 10s by the connector so a quiet outbox still lets its replication slot advance. Never reaches Kafka. |

Provisioning always generates a random Handle; Wallet receives and keeps no name. The Customer picks a readable Handle with their one change, which is not in M1.

`WalletProvisioned` carries `walletId`, `customerId` and `handle`. A generated Handle is not PII; revisit when Customers choose their own.

## Constraint registry (ADR-0007)

In M1 no client input reaches these tables (`customer_id` comes from `KycVerified`, the Handle is generated), so there are no Validation gaps.

A raised violation aborts the Postgres transaction, so the two provisioning conflicts are not raised at all: the inserts use `ON CONFLICT (<column>) DO NOTHING` and read the affected-row count. Always name the conflict column. A bare `ON CONFLICT DO NOTHING` would also swallow `uq_handle_current_wallet`, an Invariant breach. Both stay registered Expected in case another path inserts without `ON CONFLICT`.

| Constraint | Category | Fires when | Handling |
|---|---|---|---|
| `uq_wallet_customer` | Expected | Two deliveries of `KycVerified` for one Customer race | `ON CONFLICT (customer_id) DO NOTHING`; 0 rows means the Wallet exists: record the inbox row and commit |
| `pk_handle` | Expected | A generated Handle is taken (current or retired) | `ON CONFLICT (handle) DO NOTHING`; 0 rows means regenerate, up to 5 attempts in all, in the same transaction |
| `pk_inbox` | Expected | An event is redelivered | Skip it |
| `pk_wallet` | Invariant breach | The app reused an id | 500, alert |
| `pk_outbox` | Invariant breach | The app reused an event id | 500, alert |
| `ck_handle_format` | Invariant breach | The generator produced a malformed Handle | 500, alert. Becomes a Validation gap once Customers type their own Handle |
| `ck_outbox_event_version` | Invariant breach | An event version below 1 | 500, alert |
| `ck_outbox_spec_version` | Invariant breach | A CloudEvents spec version other than 1.0 | 500, alert |
| `fk_handle_wallet` | Invariant breach | A Handle for a missing Wallet | 500, alert |
| `uq_handle_current_wallet` | Invariant breach | A second current Handle for one Wallet | 500, alert |

## Grants

| Table | `wallet_app` | `wallet_debezium` |
|---|---|---|
| `wallet` | SELECT, INSERT | — |
| `handle` | SELECT, INSERT | — |
| `outbox` | SELECT, INSERT, DELETE | SELECT |
| `inbox` | SELECT, INSERT, DELETE | — |
| `debezium_heartbeat` | — | SELECT, INSERT, DELETE |

Nothing updates or deletes a Wallet or a Handle in M1, so the grants make both insert-only. The migrations create the publication `wallet_outbox` (inserts only) over `outbox` and `debezium_heartbeat`; Debezium creates its replication slot itself.

## M2: ledger, Funding, Transfers, Limits

Designed in the #33 schema session (2026-11-10). The migration is [V3__ledger_and_transfers.sql](../src/main/resources/db/migration/V3__ledger_and_transfers.sql). It assumes an empty database: M1's dev Wallets are wiped, not backfilled.

| Table | Holds |
|---|---|
| `limit_tier` | One row per tier with the four Limits and the rolling Limit Window (`limit_window`, an `interval`) that Outflow and Inflow are measured over. Seeded with `REGULAR` (24 hours); changed only by migrations. |
| `wallet` (+2 columns) | `status` (`OPEN`, `FROZEN`, `CLOSED`; anything but OPEN blocks all money movement) and `limit_tier`. Nothing changes either in M2. |
| `ledger_account` | One balance. `kind` `MAIN_BALANCE` or `DISPUTED` (Customer, has `wallet_id`; one of each per Wallet; `DISPUTED` holds what a dispute takes back from the Main Balance until it is decided) or `FUNDING_CLEARING` (System, no Wallet, may go negative). The stored `balance` is the sum of its Postings, updated under `FOR UPDATE`. |
| `journal_entry` | One atomic, immutable money movement: just an id and `posted_at`. |
| `posting` | A signed amount on one Ledger Account in one Journal Entry. Its `currency` is tied to the account's by a composite foreign key. |
| `funding` | Money entering a Wallet. Completed (with its Journal Entry) or Declined (with a reason). |
| `transfer` | Main Balance → Main Balance. Completed (one Journal Entry) or Declined (precise reason, and the broken Limit's value). Carries the sender's optional `note` (≤ 100 characters) and both parties' Handles as they were then, which is what each party is shown of the other, never a later Handle. |
| `idempotency_key` | #34's stored responses, per Customer, kept 24 hours: the request's hash, then the status, body and replayed headers (`Content-Type`, `Location`) written at the end of the same transaction (`ck_idempotency_key_response`). |
| `ledger_discrepancy` | Evidence from the reconciliation job, resolved by hand. |

**Ownership.** A Ledger Account records its Wallet (`ledger_account.wallet_id`), never the reverse. The Balance Cap is `SUM(balance)` over a Wallet's accounts, so M3's Disputed account counts without changing it. The Main Balance is found by `kind`, and Funding Clearing by `kind` and currency.

**Posting (#35).** The `Ledger` service is the only writer of balances. A movement locks every account it touches in one `SELECT … ORDER BY id FOR UPDATE` (ascending id, so movements queue rather than deadlock), checks its business rules against the locked balances (a movement that adds money to a Wallet locks all of that Wallet's Customer accounts, so the Balance Cap sees everything it holds), then inserts the Journal Entry and Postings and updates each balance relatively (`balance = balance + amount … RETURNING`), checking the result against what it computed. Without a `lock_timeout` from the caller it sets 2 s for the transaction. Every Funding locks the single Funding Clearing row, so Fundings queue on it.

**Privacy of decline reasons.** `transfer.decline_reason` is precise. The sender sees `WALLET_RECIPIENT_CANNOT_RECEIVE` in place of `WALLET_RECIPIENT_NOT_OPEN`, `WALLET_INFLOW_LIMIT_EXCEEDED` and `WALLET_BALANCE_CAP_EXCEEDED`, in the API and in `TransferDeclined`. The recipient is never told about a declined incoming Transfer.

### Constraint registry (ADR-0007)

Amounts, currencies and Handles are validated in Java before they reach these tables, so their CHECKs are Validation gaps; every money rule is an Invariant breach.

| Constraint | Category | Fires when | Handling |
|---|---|---|---|
| `pk_idempotency_key` | Expected | A retried or concurrent request reuses a key | `ON CONFLICT (customer_id, idempotency_key) DO NOTHING`; 0 rows means replay the stored response (or 422 on a different `request_hash`) |
| `uq_ledger_discrepancy_open` | Expected | The job finds an already-open mismatch again | `ON CONFLICT DO NOTHING` |
| `ck_transfer_amount_positive`, `ck_funding_amount_positive` | Validation gap | An amount ≤ 0 got past validation | 422 |
| `ck_transfer_amount_scale`, `ck_funding_amount_scale`, `ck_posting_amount_scale` | Validation gap | More decimals than the currency allows | 422 |
| `ck_transfer_currency`, `ck_funding_currency` | Validation gap | A currency other than INR | 422 |
| `ck_transfer_not_self` | Validation gap | Sending to your own Wallet got past validation | 422 |
| `ck_transfer_note` | Validation gap | A note that is blank, untrimmed, over 100 characters or has control characters got past validation | 422 |
| `ck_idempotency_key_length` | Validation gap | An empty or over-long `Idempotency-Key` got past Java's check (which answers 400 first) | 422 |
| `pk_ledger_account`, `pk_journal_entry`, `pk_transfer`, `pk_funding`, `pk_ledger_discrepancy` | Invariant breach | The app reused an id | 500, alert |
| `pk_posting` | Invariant breach | Two Postings on one account in one Journal Entry | 500, alert |
| `trg_posting_balanced` | Invariant breach | A Journal Entry's Postings don't sum to zero, or mix currencies (checked at commit) | 500, alert |
| `trg_journal_entry_has_postings` | Invariant breach | A Journal Entry without Postings (checked at commit) | 500, alert |
| `ck_posting_amount_non_zero` | Invariant breach | A zero Posting | 500, alert |
| `fk_posting_ledger_account` | Invariant breach | A Posting's currency differs from its account's, or the account is missing | 500, alert |
| `ck_ledger_account_non_negative` | Invariant breach | A Customer Ledger Account would go negative | 500, alert |
| `ck_ledger_account_owner`, `ck_ledger_account_kind`, `ck_ledger_account_currency`, `ck_ledger_account_balance_scale` | Invariant breach | A malformed Ledger Account | 500, alert |
| `uq_ledger_account_main_balance` | Invariant breach | A second Main Balance for one Wallet | 500, alert |
| `uq_ledger_account_disputed` | Invariant breach | A second Disputed account for one Wallet | 500, alert |
| `uq_ledger_account_system`, `uq_ledger_account_id_currency` | Invariant breach | A duplicate System account / id | 500, alert |
| `ck_transfer_outcome`, `ck_funding_outcome` | Invariant breach | Completed without a Journal Entry, or Declined with one or without a reason | 500, alert |
| `ck_transfer_limit_value`, `ck_funding_limit_value` | Invariant breach | A Limit decline without the Limit's value, or a value without a Limit decline | 500, alert |
| `ck_transfer_status`, `ck_funding_status`, `ck_transfer_decline_reason`, `ck_funding_decline_reason` | Invariant breach | An unknown status or reason code | 500, alert |
| `uq_transfer_journal_entry`, `uq_funding_journal_entry` | Invariant breach | One Journal Entry claimed by two Transfers or Fundings | 500, alert |
| `fk_transfer_*`, `fk_funding_*`, `fk_ledger_account_wallet`, `fk_posting_journal_entry`, `fk_ledger_discrepancy_*`, `fk_wallet_limit_tier` | Invariant breach | A reference to a missing row | 500, alert |
| `ck_wallet_status` | Invariant breach | An unknown Wallet status | 500, alert |
| `ck_idempotency_key_request_hash`, `ck_idempotency_key_response_status`, `ck_idempotency_key_expiry`, `ck_idempotency_key_response` | Invariant breach | The platform wrote a malformed key row | 500, alert |
| `ck_ledger_discrepancy_*` | Invariant breach | The job wrote a malformed discrepancy | 500, alert |
| `pk_limit_tier`, `ck_limit_tier_*` | — | Only migrations write `limit_tier`; a bad row fails the migration | — |

### Grants

| Table | `wallet_app` |
|---|---|
| `limit_tier` | SELECT |
| `wallet` | SELECT, INSERT (unchanged) |
| `ledger_account` | SELECT, INSERT, UPDATE (balance). The column grant is also what `SELECT … FOR UPDATE` needs. |
| `journal_entry`, `posting`, `funding`, `transfer` | SELECT, INSERT: the ledger is insert-only, so Journal Entries are immutable |
| `idempotency_key` | SELECT, INSERT, DELETE, UPDATE (response_status, response_body, response_headers) |
| `ledger_discrepancy` | SELECT, INSERT: resolving is a human's job |

`wallet_debezium` gets nothing new: the new events go through the existing `outbox`.

## M3: Funding lifecycle (#50)

The migration is [V4__funding_lifecycle.sql](../src/main/resources/db/migration/V4__funding_lifecycle.sql). It assumes no Funding rows: M2's dev Fundings are wiped, not migrated.

| Table | Change |
|---|---|
| `limit_tier` | `funding_maximum` (largest single top-up, ₹50,000 on `REGULAR`) and `funding_limit` (₹1,00,000 over the tier's `limit_window`). `funding_maximum ≤ funding_limit ≤ balance_cap`. |
| `funding` | A lifecycle: `PENDING` → `COMPLETED` \| `DECLINED` \| `CANCELLED`. `id` is the top-up id from payment-service (no default), which makes Open Funding idempotent. `settled_at` records when it left PENDING. New decline codes `WALLET_FUNDING_MAXIMUM_EXCEEDED` and `WALLET_FUNDING_LIMIT_EXCEEDED`, each with the Limit's value. |

**Reservation.** A PENDING Funding is the reservation: it counts towards the Funding Limit (with COMPLETED ones in the window) and towards the Balance Cap headroom (with what the Wallet holds) until it settles. DECLINED and CANCELLED count towards neither.

### Constraint registry (ADR-0007), additions

| Constraint | Category | Fires when | Handling |
|---|---|---|---|
| `ck_funding_outcome` (rewritten) | Invariant breach | Completed without a Journal Entry; Declined without a reason; Pending or Cancelled with either | 500, alert |
| `ck_funding_settled_at` | Invariant breach | A PENDING Funding with `settled_at`, or a settled one without | 500, alert |
| `ck_funding_limit_value` (rewritten) | Invariant breach | A Limit decline (Funding Maximum, Funding Limit, Balance Cap) without the Limit's value, or a value without one | 500, alert |
| `ck_limit_tier_funding_*` | — | Only migrations write `limit_tier`; a bad row fails the migration | — |

### Grants, additions

| Table | `wallet_app` |
|---|---|
| `funding` | + UPDATE (status, decline_reason, limit_value, journal_entry_id, settled_at): a Funding changes once, out of PENDING, guarded by `WHERE status = 'PENDING'`. Amount, Wallet and `created_at` stay immutable, and Journal Entries stay insert-only. |

## M3: Disputes (#54)

The migrations are [V5__disputed_ledger_account.sql](../src/main/resources/db/migration/V5__disputed_ledger_account.sql) (the `DISPUTED` Ledger Account kind, see the `ledger_account` row above) , [V6__dispute_hold.sql](../src/main/resources/db/migration/V6__dispute_hold.sql) and [V7__dispute_hold_activity.sql](../src/main/resources/db/migration/V7__dispute_hold_activity.sql) (Activity's indexes). V5 assumes no Wallet rows: no backfill.

| Table | Change |
|---|---|
| `funding` | `uq_funding_id_wallet_currency`, so a dispute hold's foreign key can name the Funding's Wallet and currency too. |
| `dispute_hold` (new) | Money a Stripe dispute holds back, keyed by the dispute id (opaque text). Points at the disputed top-up's Funding, its Wallet and currency. `held_amount` is `min(disputed_amount, Main Balance)` when the hold ran, fixed for good; it may be zero (the Customer had spent it), and the row is kept so a retry doesn't measure again. `HELD` → `RELEASED` (Disputed → Main Balance) \| `FORFEITED` (Disputed → Funding Clearing), with the Journal Entry in and the one out, both null exactly when nothing was held (a Posting is never zero). |

**Activity.** A hold that held money is up to two Activity items: the hold at `held_at`, and a release at `resolved_at`. Each pages on its instant and the Journal Entry that moved the money (the hold's own key is Stripe's text id), served by the partial indexes `ix_dispute_hold_wallet_held` and `ix_dispute_hold_wallet_released`. A zero hold is in neither.

**Locking.** Every hold, release and forfeit locks the whole Wallet before reading `dispute_hold`: a `FOR UPDATE` on a row that doesn't exist yet locks nothing. `pk_dispute_hold` is the backstop if that's ever skipped.

### Constraint registry (ADR-0007), additions

| Constraint | Category | Fires when | Handling |
|---|---|---|---|
| `ck_dispute_hold_dispute_id`, `ck_dispute_hold_currency`, `ck_dispute_hold_amount_scale`, `ck_dispute_hold_disputed_positive` | Validation gap | A dispute id that is empty or over 255 characters, or an amount the activity's parsing should have refused, got past Java | Non-retryable activity failure |
| `pk_dispute_hold` | Invariant breach | A second hold for one dispute: the Wallet lock was skipped | Activity fails, alert |
| `ck_dispute_hold_held_range`, `ck_dispute_hold_status`, `ck_dispute_hold_hold_entry`, `ck_dispute_hold_resolution` | Invariant breach | A hold outside zero to the disputed amount, an unknown status, or Journal Entries that don't match what was held and resolved | Activity fails, alert |
| `uq_dispute_hold_hold_entry`, `uq_dispute_hold_resolution_entry` | Invariant breach | One Journal Entry claimed by two holds | Activity fails, alert |
| `uq_funding_id_wallet_currency`, `fk_dispute_hold_*` | Invariant breach | A hold for a missing Funding, Wallet or Journal Entry, or a Wallet or currency its Funding doesn't have | Activity fails, alert |

### Grants, additions

| Table | `wallet_app` |
|---|---|
| `dispute_hold` | SELECT, INSERT, UPDATE (status, resolution_journal_entry_id, resolved_at): a hold is resolved once, out of HELD, guarded by `WHERE status = 'HELD'`. What was disputed and held stays immutable. |

## One dispute per Funding, Transfer Customers, pending index

The migration is [V8__dispute_per_funding_and_transfer_customers.sql](../src/main/resources/db/migration/V8__dispute_per_funding_and_transfer_customers.sql). It backfills the new `transfer` columns from `wallet`.

| Table | Change |
|---|---|
| `dispute_hold` | `uq_dispute_hold_funding`: one dispute per Funding. Stripe allows one dispute per charge, and a top-up is one charge, so a second dispute id for a Funding is a bug, never a second hold. |
| `wallet` | `uq_wallet_id_customer`, so a Transfer's foreign keys can name the Wallet's Customer too. |
| `transfer` | `sender_customer_id` and `recipient_customer_id`, copied from the two Wallets when the Transfer is made. A Wallet's Customer never changes; the composite foreign keys make sure the copy matches. Listing Transfers with their parties no longer joins `wallet`. |
| `funding` | `ix_funding_wallet_pending (wallet_id) INCLUDE (amount) WHERE status = 'PENDING'`: the PENDING total that every Transfer, top-up and limits read sums no longer scans the Wallet's whole funding history. |

### Constraint registry (ADR-0007), additions

| Constraint | Category | Fires when | Handling |
|---|---|---|---|
| `uq_dispute_hold_funding` | Invariant breach | A second dispute id for one Funding | Checked first under the Wallet lock: non-retryable `DISPUTE_HOLD_MISMATCH`. The index is the backstop: 500, alert |
| `uq_wallet_id_customer`, `fk_transfer_sender_customer`, `fk_transfer_recipient_customer` | Invariant breach | A Transfer's Customer that is not its Wallet's | 500, alert |

## Deferred

- **Wallet status changes** (freeze, unfreeze, close): who sets them, the allowed transitions, and closing a Wallet that still holds money (a System Ledger Account for seized funds, under a legal process). "Close only when empty" spans tables, so it will be Java under a lock, not a CHECK. Also freezing an account on a ledger discrepancy.
- **Tiers from KYC:** `KycVerified` doesn't carry a tier yet; every Wallet is `REGULAR`.
- **Pots** (shelved from M3): `POT` Ledger Accounts and `pot.ledger_account_id`. Funding's payment-service reference and refunds landed in M3 differently: the Funding's id is the top-up id, and refunds are payment-service's saga.
- **Changing the Handle (once):** adds `UPDATE (retired_at)` on `handle`, a `seq smallint CHECK (seq IN (0, 1))` with `UNIQUE (wallet_id, seq)` to cap a Wallet at two Handles without a trigger, and flips `ck_handle_format` to Validation gap.
- Balances live on Ledger Accounts, never on `wallet`.
