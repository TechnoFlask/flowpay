# Admin reporting is a read model built from events, holding no personal data

Admins need dashboard numbers: daily pay-ins and Transfer volume, and current counts of Wallets and disputes. Those facts live in wallet-service's and payment-service's tables, which are private to their services (ADR-0005) and hold personal data. So a new `reporting-service` owns its own `reporting` database and fills it by consuming the events the other contexts already publish through their outboxes (ADR-0002): a CQRS read model, and the usual split between the transactional databases (OLTP) and a store shaped for analytical reads (OLAP). It serves JSON under `/v1/admin/` to the `admin` role only (ADR-0010). It never reads another service's tables and publishes nothing, so it has no outbox.

The response's shape is the access control. The store keeps only what the dashboards show, so a field that isn't stored can't be leaked by a query, a bug or a log line. Consumer DTOs list only the fields they use (event id, amount, currency, event time) and ignore the rest explicitly (`@JsonIgnoreProperties(ignoreUnknown = true)`); a Transfer event's Customer IDs, Handles and note never reach the service's memory past deserialization. Payloads are never logged.

## Considered Options

- **Admin endpoints in each service, over its production tables**: rejected. Every service grows a second, analytical read path on its OLTP schema and load, and each would need its own care to never return rows or personal data.
- **Grafana (or any BI tool) over a read replica**: rejected. Authorization would move into database grants and the tool's own users, outside `platform.authz`, and the replica holds every column, personal data included.
- **A stored allowlist of tables and fields an admin may query**: rejected. It can't express "sums, never rows"; it would span every service's database, against ADR-0005; and it grows into a query engine with column filtering.
- **Replaying Kafka on each page load**: rejected. Topic retention would quietly shrink "all-time" numbers, and every load would rescan all history. Replay is for rebuilding the projections, not for answering requests.
- **Kafka Streams state stores**: not needed. They aggregate as events arrive, with exactly-once; at FlowPay's volume, landing minimal facts in Postgres and aggregating when queried (`GROUP BY day`) is simpler, and a metric's bug is fixed by changing a query instead of rebuilding a store.

## Consequences

- Flows (pay-ins, Transfers) are fact tables, one row per event keyed by its event id, bucketed by the event's own time (`ce_time`) in India's time zone, not by when it was consumed: a late event lands on its own day. Stocks (Wallets, disputes) are one row per entity whose status only moves forward.
- Granularity is the privacy guard against casual exposure: daily buckets only, no rows, no free-form filters, and no real-time totals (a live counter leaks each event as its delta). Small buckets aren't suppressed: admins are hand-provisioned staff, and suppression would only hold with no roll-ups, which the service doesn't serve.
- The service consumes through the platform's `EventDispatcher` like every consumer, so it skips unhandled types (ADR-0011), sends malformed records to the DLT and keeps the platform `inbox`. The fact tables' event-id keys and the stocks' forward-only writes are a second guard against duplicates.
- The numbers are eventually consistent: as fresh as the slowest relay and consumer. Today's bucket is served marked partial.
- A projection is rebuilt by resetting its consumer group's offsets, but only as far back as topic retention reaches; the projection tables are the durable copy.
- An event's contract now has one more consumer to keep compatible (ADR-0011); a payload change that drops a field reporting reads is a breaking change.
