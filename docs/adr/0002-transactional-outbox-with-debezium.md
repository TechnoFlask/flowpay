# Events are published through a transactional outbox relayed by Debezium

Publishing to Kafka directly after a database commit is a dual write: a crash in between loses the event, and publishing before the commit can announce changes that later roll back. Each service therefore writes its events to its own `outbox` table in the same transaction as the state change, and Debezium (Postgres logical replication plus the Outbox Event Router) relays them to Kafka. We chose CDC over an in-app polling relay for lower latency and zero polling load on the database, accepting Kafka Connect as extra infrastructure.

## Consequences

- Delivery is at-least-once. Consumers deduplicate with an inbox (processed-events) table written in the same transaction as their side effect.
- **Operational risk:** while a connector is down, its replication slot makes Postgres keep WAL indefinitely, which can fill the disk. Slot lag must be monitored.
- Event payloads are JSON for now. Avro or Protobuf with a schema registry is a planned upgrade.
- No service runs CDC on another service's tables. Other contexts see only the published events.
