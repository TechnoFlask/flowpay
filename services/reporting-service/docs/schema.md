# Reporting: schema

The platform inbox (#66), the pay-in and Transfer facts (#67, with the summary's index from #69) and the Wallet and dispute stocks (#68). Migrations: [V1__inbox.sql](../src/main/resources/db/migration/V1__inbox.sql), [V2__flow_facts.sql](../src/main/resources/db/migration/V2__flow_facts.sql), [V3__stocks.sql](../src/main/resources/db/migration/V3__stocks.sql), [V4__wallet_opened_on.sql](../src/main/resources/db/migration/V4__wallet_opened_on.sql).

| Table | Holds |
|---|---|
| `inbox` | Processed events, keyed by `(consumer_group, event_id)` and written by the platform's `EventDispatcher`. Kept 14 days, past the topics' and DLTs' 7 days each, then purged by the service. |
| `flow_fact` | One row per `FundingCompleted` or `TransferCompleted`: its event id, its flow's code, slot, amount and currency. Kept for good: it is the projections' durable copy. |
| `wallet` | One row per provisioned Wallet, keyed by its Wallet id, with the India day it was opened (null if counted before V4). The Wallet count is its row count. |
| `dispute` | One row per dispute, keyed by Stripe's dispute id (opaque: `dp_…` or `du_…`): its status rank and the disputed amount and currency. |

Every flow shares `flow_fact`, since they have the same columns: a new flow (pay-outs) is a new code, not a new table. `flow` is `FlowFactRepository`'s code, FUNDING (1) and TRANSFER (2), written there by hand and never the enum's ordinal; nothing reads it back from a row.

A fact's `slot` is the event's `ce_time` cut down to the start of its 15-minute bucket, in UTC. Every time zone's offset is a whole number of 15 minutes, so the slot gives the right calendar day in any zone; the IST day is derived when queried (`(slot AT TIME ZONE 'Asia/Kolkata')::date`), never stored. The key is the event id, not the Funding's or Transfer's id: event ids are random UUIDs made per event, so one key serves every flow. Nothing that names a Customer, Wallet, Handle or note is stored (ADR-0014).

A Wallet row is keyed by its Wallet id, so the count is of Wallets, not events: one Wallet published twice, under two event ids, is one row. A Wallet id is a random UUID that names no person; `WalletProvisioned`'s Customer id and Handle are never read. A dispute row must be found again to move it, so it is keyed by the dispute's own id. Its `status` is `DisputeStatus`'s rank, OPEN (1) < LOST (2) < WON (3), written by hand in the enum and never its ordinal. One upsert compares the ranks in its own `WHERE`, under the row's lock, so it only moves a row up: the order events arrive in, a late win (LOST then WON) and a redelivery all leave the right status, and a dispute is one row however many events it has.

Amounts and currencies follow wallet-service's checks (ADR-0004): INR only for now, at most two decimals, with no declared precision (Postgres would round before the check ran). The payloads refuse anything else first, so an event in a currency wallet-service adds later goes to the DLT until reporting adds it too.

The facts are kept for good and the summary reads one flow over at most 31 days, so `flow_fact` has an index on `(flow, slot)` (`ix_flow_fact_flow_slot`): a read touches only its flow's rows in its range, at the cost of one more index write per fact. The stocks have none beyond their keys: the summary counts and sums all of their rows.

Reporting publishes no events, so there is no `outbox`, no publication and no `reporting_debezium` role.

## Constraint registry (ADR-0007)

`ReportingConstraints`, in the service's `persistence` package. No client input reaches these tables, only events, so there are no Validation gaps.

| Constraint | Category | Fires when | Handling |
|---|---|---|---|
| `pk_inbox` | Expected | An event is redelivered | `ON CONFLICT (consumer_group, event_id) DO NOTHING`; 0 rows means skip |
| `pk_flow_fact` | Expected | An event gets past the inbox again (its inbox row purged, then replayed) | `ON CONFLICT ON CONSTRAINT … DO NOTHING`; 0 rows means skip |
| `ck_flow_fact_flow` | Invariant breach | A code no flow has | Only `FlowFactRepository`'s codes are written; left to raise, the event goes to the DLT |
| `ck_flow_fact_slot` | Invariant breach | A slot not on a quarter hour of UTC | `Slot` cuts every time down first; left to raise, the event goes to the DLT |
| `ck_flow_fact_amount` | Invariant breach | A zero or negative amount | The payload refuses it first, as a poison event; left to raise, the event goes to the DLT |
| `ck_flow_fact_currency`, `ck_flow_fact_scale` | Invariant breach | A currency other than INR, or more than two decimals | The payload refuses it first, as a poison event; left to raise, the event goes to the DLT |
| `pk_wallet` | Expected | An event gets past the inbox again, or a second event names the same Wallet | `ON CONFLICT ON CONSTRAINT pk_wallet DO NOTHING`; 0 rows means skip |
| `pk_dispute` | Expected | A second event for a dispute | `ON CONFLICT ON CONSTRAINT pk_dispute DO UPDATE SET status … WHERE dispute.status < excluded.status`; 0 rows means it was at or past that status |
| `ck_dispute_id`, `ck_dispute_amount` | Invariant breach | A blank or over-long id, or a non-positive amount | The payload refuses it first, as a poison event; left to raise, the event goes to the DLT |
| `ck_dispute_currency`, `ck_dispute_scale` | Invariant breach | A currency other than INR, or more than two decimals | The payload refuses it first, as a poison event; left to raise, the event goes to the DLT |
| `ck_dispute_status` | Invariant breach | A rank no `DisputeStatus` has | Only `DisputeStatus` ranks are written; left to raise, the event goes to the DLT |

## Grants

| Table | `reporting_app` |
|---|---|
| `inbox` | SELECT, INSERT, DELETE |
| `flow_fact`, `wallet` | SELECT, INSERT |
| `dispute` | SELECT, INSERT, UPDATE (`status`) |

A fact or a Wallet row is written once and never changed, so those tables are insert-only. A dispute row moves only its status; its id and amount stay as first written.

## Consumer groups

One per projection, so each is rebuilt alone by resetting its offsets (ADR-0014). The pay-in and Transfer projections share `flow_fact` but keep their own groups, so either is still rebuilt alone:

| Group | Topic | Handles | Skips |
|---|---|---|---|
| `reporting-service.funding-facts` | `flowpay.wallet.wallet` | `FundingCompleted` v1 | every other type |
| `reporting-service.transfer-facts` | `flowpay.wallet.transfer` | `TransferCompleted` v1 | every other type |
| `reporting-service.wallets` | `flowpay.wallet.wallet` | `WalletProvisioned` v1 | every other type |
| `reporting-service.disputes` | `flowpay.payment.dispute` | `DisputeOpened`, `DisputeWon`, `DisputeLost` v1 | every other type |

A flow event without `ce_time`, or any event whose amount isn't a positive plain decimal with at most two decimals, or whose currency isn't INR, goes to the DLT at once: a fact's day can only be its own. So does a dispute event with a blank id, and a `WalletProvisioned` without a Wallet id or a `ce_time`.

## Rebuilding a projection

Every table here is written idempotently (a key that does nothing on conflict, or a status that only moves up), so a replay onto the existing rows is safe. To rebuild one projection:

1. **Never truncate its table first.** The topics keep 7 days, so a replay brings back only the last week; every older row would be lost for good, since the table is the only durable copy. `flow_fact` holds both flows, so emptying it would lose the other projection's history too.
2. **Delete its consumer group's rows from `inbox`, then reset that group's offsets.** The inbox keeps 14 days, longer than the topics, so every event still on the topic still has an inbox row: with the offsets reset alone, the dispatcher skips each as a duplicate and the replay changes nothing.

The end-to-end tests (`e2e`, `ReportingRebuildTest`) do both kinds of replay and check that the summary is the same afterwards. The first deletes the inbox and offsets as above and keeps the rows. The second also empties every table, which is safe there only because every event in that stack is minutes old.

A replay can't undo a row moved too far: a dispute a bug marked WON stays WON whatever events come again, and a fact a bug wrote wrongly stays. That takes a repair migration (for a fact, a `DELETE … WHERE flow = …` of the bad rows, then the rebuild above).
