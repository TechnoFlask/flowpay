# Reporting: schema

The platform inbox (#66), the pay-in and Transfer facts (#67) and the Wallet and dispute stocks (#68). Migrations: [V1__inbox.sql](../src/main/resources/db/migration/V1__inbox.sql), [V2__flow_facts.sql](../src/main/resources/db/migration/V2__flow_facts.sql), [V3__stocks.sql](../src/main/resources/db/migration/V3__stocks.sql), and the summary's (#69) index, [V4__fact_slot_index.sql](../src/main/resources/db/migration/V4__fact_slot_index.sql).

| Table | Holds |
|---|---|
| `inbox` | Processed events, keyed by `(consumer_group, event_id)` and written by the platform's `EventDispatcher`. Kept 14 days, past the topics' and DLTs' 7 days each, then purged by the service. |
| `funding_fact` | One row per `FundingCompleted`: its event id, slot, amount and currency. Kept for good: it is the projection's durable copy. |
| `transfer_fact` | One row per `TransferCompleted`, with the same four columns. |
| `wallet` | One row per `WalletProvisioned`, keyed by its event id and nothing else. The Wallet count is its row count. |
| `dispute` | One row per dispute, keyed by Stripe's dispute id (opaque: `dp_…` or `du_…`): its status rank and the disputed amount and currency. |

A fact's `slot` is the event's `ce_time` cut down to the start of its 15-minute bucket, in UTC. Every time zone's offset is a whole number of 15 minutes, so the slot gives the right calendar day in any zone; the IST day is derived when queried (`(slot AT TIME ZONE 'Asia/Kolkata')::date`), never stored. The key is the event id, not the Funding's or Transfer's id, and nothing that names a Customer, Wallet, Handle or note is stored (ADR-0014).

A Wallet row never moves, so it is keyed by its event id like a fact, and nothing links it to wallet-service's rows once the event is gone. The cost: if wallet-service ever published one Wallet twice under two event ids, it would count twice. A dispute row must be found again to move it, so it is keyed by the dispute's own id. Its `status` is `DisputeStatus`'s rank, OPEN (1) < LOST (2) < WON (3), written by hand in the enum and never its ordinal. One upsert compares the ranks in its own `WHERE`, under the row's lock, so it only moves a row up: the order events arrive in, a late win (LOST then WON) and a redelivery all leave the right status, and a dispute is one row however many events it has.

The facts are kept for good and the summary reads at most 31 days of them, so each fact table has an index on `slot` (`ix_funding_fact_slot`, `ix_transfer_fact_slot`): a read touches only its range's rows, at the cost of one more index write per fact. The stocks have none beyond their keys: the summary counts and sums all of their rows.

Reporting publishes no events, so there is no `outbox`, no publication and no `reporting_debezium` role.

## Constraint registry (ADR-0007)

No client input reaches these tables, only events, so there are no Validation gaps.

| Constraint | Category | Fires when | Handling |
|---|---|---|---|
| `pk_inbox` | Expected | An event is redelivered | `ON CONFLICT (consumer_group, event_id) DO NOTHING`; 0 rows means skip |
| `pk_funding_fact`, `pk_transfer_fact` | Expected | An event gets past the inbox again (its inbox row purged, then replayed) | `ON CONFLICT ON CONSTRAINT … DO NOTHING`; 0 rows means skip |
| `ck_funding_fact_slot`, `ck_transfer_fact_slot` | Invariant breach | A slot not on a quarter hour of UTC | `Slot` cuts every time down first; left to raise, the event goes to the DLT |
| `ck_funding_fact_amount`, `ck_transfer_fact_amount` | Invariant breach | A zero or negative amount | The payload refuses it first, as a poison event; left to raise, the event goes to the DLT |
| `pk_wallet` | Expected | An event gets past the inbox again | `ON CONFLICT ON CONSTRAINT pk_wallet DO NOTHING`; 0 rows means skip |
| `pk_dispute` | Expected | A second event for a dispute | `ON CONFLICT ON CONSTRAINT pk_dispute DO UPDATE SET status … WHERE dispute.status < excluded.status`; 0 rows means it was at or past that status |
| `ck_dispute_id`, `ck_dispute_amount` | Invariant breach | A blank or over-long id, or a non-positive amount | The payload refuses it first, as a poison event; left to raise, the event goes to the DLT |
| `ck_dispute_status` | Invariant breach | A rank no `DisputeStatus` has | Only `DisputeStatus` ranks are written; left to raise, the event goes to the DLT |

## Grants

| Table | `reporting_app` |
|---|---|
| `inbox` | SELECT, INSERT, DELETE |
| `funding_fact`, `transfer_fact`, `wallet` | SELECT, INSERT |
| `dispute` | SELECT, INSERT, UPDATE (`status`) |

A fact or a Wallet row is written once and never changed, so those tables are insert-only. A dispute row moves only its status; its id and amount stay as first written.

## Consumer groups

One per projection, so each is rebuilt alone by resetting its offsets (ADR-0014):

| Group | Topic | Handles | Skips |
|---|---|---|---|
| `reporting-service.funding-facts` | `flowpay.wallet.wallet` | `FundingCompleted` v1 | every other type |
| `reporting-service.transfer-facts` | `flowpay.wallet.transfer` | `TransferCompleted` v1 | every other type |
| `reporting-service.wallets` | `flowpay.wallet.wallet` | `WalletProvisioned` v1 | every other type |
| `reporting-service.disputes` | `flowpay.payment.dispute` | `DisputeOpened`, `DisputeWon`, `DisputeLost` v1 | every other type |

A flow event without `ce_time`, or any event whose amount isn't a positive plain decimal, goes to the DLT at once: a fact's day can only be its own. A dispute event with a blank id goes there too.

## Rebuilding a projection

Every table here is written idempotently (a key that does nothing on conflict, or a status that only moves up), so a replay onto the existing rows is safe. To rebuild one projection:

1. **Never truncate its table first.** The topics keep 7 days, so a replay brings back only the last week; every older row would be lost for good, since the table is the only durable copy.
2. **Delete its consumer group's rows from `inbox`, then reset that group's offsets.** The inbox keeps 14 days, longer than the topics, so every event still on the topic still has an inbox row: with the offsets reset alone, the dispatcher skips each as a duplicate and the replay changes nothing.

The end-to-end tests (`e2e`, `ReportingRebuildTest`) do both kinds of replay and check that the summary is the same afterwards. The first deletes the inbox and offsets as above and keeps the rows. The second also empties every table, which is safe there only because every event in that stack is minutes old.

A replay can't undo a row moved too far: a dispute a bug marked WON stays WON whatever events come again. That takes a repair migration.
