# Wallet: M1 schema

Designed in the #6 schema session (2026-11-06) from issue #11. The migration is [V1__wallet.sql](../src/main/resources/db/migration/V1__wallet.sql).

M1 only provisions Wallets. Money, Pots, Limits and the ledger arrive in later milestones, each with its own migration. The ledger will add `ledger_account` and hang it off `wallet` (`wallet.ledger_account_id`, `pot.ledger_account_id`); `customer_id` stays on `wallet` alone.

| Table | Holds |
|---|---|
| `wallet` | One row per Verified Customer: `customer_id` (the token's `sub`) and `provisioned_at`. No PII. |
| `handle` | Every Handle ever assigned. The current one has `retired_at` null. Retired Handles stay, so the primary key alone stops reassignment. |
| `outbox` | Events, inserted and deleted in the same transaction (ADR-0002). Payloads never carry PII. |
| `inbox` | Processed events, keyed by `(consumer_group, event_id)`. Rows are kept at least as long as the topics' retention. |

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
| `fk_handle_wallet` | Invariant breach | A Handle for a missing Wallet | 500, alert |
| `uq_handle_current_wallet` | Invariant breach | A second current Handle for one Wallet | 500, alert |

## Grants

| Table | `wallet_app` | `wallet_debezium` |
|---|---|---|
| `wallet` | SELECT, INSERT | — |
| `handle` | SELECT, INSERT | — |
| `outbox` | SELECT, INSERT, DELETE | SELECT |
| `inbox` | SELECT, INSERT, DELETE | — |

Nothing updates or deletes a Wallet or a Handle in M1, so the grants make both insert-only. The migration creates the publication `wallet_outbox` (inserts only); Debezium creates its replication slot itself.

## Deferred

- **Changing the Handle (once):** adds `UPDATE (retired_at)` on `handle`, a `seq smallint CHECK (seq IN (0, 1))` with `UNIQUE (wallet_id, seq)` to cap a Wallet at two Handles without a trigger, and flips `ck_handle_format` to Validation gap.
- **Wallet status** (frozen, closed), **Limits** and **balances** arrive with their features. Balances live on Ledger Accounts, never on `wallet`.
