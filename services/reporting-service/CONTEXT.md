# Reporting

Gives FlowPay's admins dashboard numbers without touching another service's tables (ADR-0014). It consumes other contexts' events into its own projections, which hold no personal data, and serves them under `/v1/admin/` to the `admin` role only. It never reads another service's tables and publishes nothing.

## Language

**Admin**:
FlowPay staff who read the reporting dashboards. A Keycloak realm role beside `ops`, not above it: an admin moves no money and takes none of `ops`'s actions. Exists only through the realm config.
_Avoid_: Superuser, Operator (that is `ops`)

**Projection**:
A table this service fills from events, shaped for one dashboard question. Rebuilt by replaying its events, as far back as topic retention reaches (`docs/schema.md` has the steps; resetting offsets alone isn't enough).
_Avoid_: Replica (a replica copies another service's rows; a projection keeps only what is shown)

**Fact**:
One row per event that moved money (a pay-in, a Transfer): its event id, which flow it is, its Slot, amount and currency, and nothing else. Keyed by the event id, never the Funding's or Transfer's own id. Daily totals are sums of facts.

**Pay-in**:
A completed Funding: money arriving in a Wallet from outside FlowPay. A declined one moved nothing and is no fact.
_Avoid_: Top-up (that is payment-service's side of it)

**Slot**:
The 15-minute bucket, in UTC, that a fact's event fell in: all of its time a fact keeps. It lies within one calendar day in any time zone, so a Day can always be derived from it.

**Stock**:
A current count of things, with no history. Wallets: one row per provisioned Wallet, keyed by its Wallet id, so a Wallet is counted once however many events name it, with the India day it was opened. Disputes: one row per dispute, keyed by its own id so later events find it, with a status that only moves up (OPEN < LOST < WON, so a late win counts) and the disputed amount. Counts are per dispute, never per event.

**Dispute status**:
OPEN, LOST or WON, as the counts see a dispute: ranked, and a row only moves up the rank. Inquiries and dropped disputes are never counted.
_Avoid_: payment-service's Dispute status, which has INQUIRY and DROPPED too

**Day**:
An India calendar day, derived from a fact's Slot when queried and never stored: so from the event's own time (`ce_time`), never from when it was consumed. Today's is served marked partial.

**Summary**:
The admin dashboard's one read: a range of Days, today and up to 30 before it, then the Stocks now. Every sum is per currency with its count, since sums in different currencies never add up; a Day when nothing happened is there with empty lists, never a zero in a made-up currency. Read as one snapshot. Today is the service clock's, not the database's.

## Relationships

- **Wallet, Payment → Reporting**: Reporting consumes their events (ADR-0002, ADR-0011), skipping every type it doesn't handle. The event contracts in `libs/contracts` are the only thing they share.
