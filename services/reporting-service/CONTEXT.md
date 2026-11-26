# Reporting

Gives FlowPay's admins dashboard numbers without touching another service's tables (ADR-0014). It consumes other contexts' events into its own projections, which hold no personal data, and serves them under `/v1/admin/` to the `admin` role only. It never reads another service's tables and publishes nothing.

## Language

**Admin**:
FlowPay staff who read the reporting dashboards. A Keycloak realm role beside `ops`, not above it: an admin moves no money and takes none of `ops`'s actions. Exists only through the realm config.
_Avoid_: Superuser, Operator (that is `ops`)

**Projection**:
A table this service fills from events, shaped for one dashboard question. Rebuilt by replaying its events, as far back as topic retention reaches.
_Avoid_: Replica (a replica copies another service's rows; a projection keeps only what is shown)

**Fact**:
One row per event that moved money (a pay-in, a Transfer): its event id, IST day, amount and currency, and nothing else. Daily totals are sums of facts.

**Stock**:
A current count of things (Wallets, disputes by status), one row per entity, whose status only moves forward. Current values only, with no history.

**Day**:
An India calendar day, taken from the event's own time (`ce_time`), never from when it was consumed. Today's is served marked partial.

## Relationships

- **Wallet, Payment → Reporting**: Reporting consumes their events (ADR-0002, ADR-0011), skipping every type it doesn't handle. The event contracts in `libs/contracts` are the only thing they share.
