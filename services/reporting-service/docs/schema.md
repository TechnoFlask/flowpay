# Reporting: schema

The platform inbox (#66) and the pay-in and Transfer facts (#67); each later projection arrives with the issue that fills it. Migrations: [V1__inbox.sql](../src/main/resources/db/migration/V1__inbox.sql), [V2__flow_facts.sql](../src/main/resources/db/migration/V2__flow_facts.sql).

| Table | Holds |
|---|---|
| `inbox` | Processed events, keyed by `(consumer_group, event_id)` and written by the platform's `EventDispatcher`. Kept 14 days, past the topics' and DLTs' 7 days each, then purged by the service. |
| `funding_fact` | One row per `FundingCompleted`: its event id, slot, amount and currency. Kept for good: it is the projection's durable copy. |
| `transfer_fact` | One row per `TransferCompleted`, with the same four columns. |

A fact's `slot` is the event's `ce_time` cut down to the start of its 15-minute bucket, in UTC. Every time zone's offset is a whole number of 15 minutes, so the slot gives the right calendar day in any zone; the IST day is derived when queried (`(slot AT TIME ZONE 'Asia/Kolkata')::date`), never stored. The key is the event id, not the Funding's or Transfer's id, and nothing that names a Customer, Wallet, Handle or note is stored (ADR-0014).

Reporting publishes no events, so there is no `outbox`, no publication and no `reporting_debezium` role.

## Constraint registry (ADR-0007)

No client input reaches these tables, only events, so there are no Validation gaps.

| Constraint | Category | Fires when | Handling |
|---|---|---|---|
| `pk_inbox` | Expected | An event is redelivered | `ON CONFLICT (consumer_group, event_id) DO NOTHING`; 0 rows means skip |
| `pk_funding_fact`, `pk_transfer_fact` | Expected | An event gets past the inbox again (its inbox row purged, then replayed) | `ON CONFLICT ON CONSTRAINT … DO NOTHING`; 0 rows means skip |
| `ck_funding_fact_slot`, `ck_transfer_fact_slot` | Invariant breach | A slot not on a quarter hour of UTC | `Slot` cuts every time down first; left to raise, the event goes to the DLT |
| `ck_funding_fact_amount`, `ck_transfer_fact_amount` | Invariant breach | A zero or negative amount | The payload refuses it first, as a poison event; left to raise, the event goes to the DLT |

## Grants

| Table | `reporting_app` |
|---|---|
| `inbox` | SELECT, INSERT, DELETE |
| `funding_fact`, `transfer_fact` | SELECT, INSERT |

A fact is written once and never changed, so the grants make both fact tables insert-only.

## Consumer groups

One per projection, so each is rebuilt alone by resetting its offsets (ADR-0014):

| Group | Topic | Handles | Skips |
|---|---|---|---|
| `reporting-service.funding-facts` | `flowpay.wallet.wallet` | `FundingCompleted` v1 | every other type |
| `reporting-service.transfer-facts` | `flowpay.wallet.transfer` | `TransferCompleted` v1 | every other type |

An event without `ce_time`, or whose amount isn't a positive plain decimal, goes to the DLT at once: its day can only be its own.
