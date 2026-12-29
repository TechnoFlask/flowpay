# Events are published through a transactional outbox relayed by Debezium

Publishing to Kafka directly after a database commit is a dual write: a crash in between loses the event, and publishing before the commit can announce changes that later roll back. Each service therefore writes its events to its own `outbox` table in the same transaction as the state change, and Debezium (Postgres logical replication plus the Outbox Event Router) relays them to Kafka. We chose CDC over an in-app polling relay for lower latency and zero polling load on the database, accepting Kafka Connect as extra infrastructure.

## Consequences

- Delivery is at-least-once. Consumers deduplicate with an inbox (processed-events) table written in the same transaction as their side effect.
- **Operational risk:** while a connector is down, its replication slot makes Postgres keep WAL indefinitely, which can fill the disk. Slot lag must be monitored.
- Event payloads are JSON for now. Avro or Protobuf with a schema registry is a planned upgrade.
- No service runs CDC on another service's tables. Other contexts see only the published events.

## Amendment (2026-11-09, #10): external calls happen before the inbox transaction

A handler that calls an external system (the Identity Registry in #10) must not hold the inbox transaction, and its database connection, open across a call that can take seconds and be retried. Such a handler is a `PreparedEventHandler`. It works in two steps:

1. `prepare` runs outside any transaction.
2. `handle` runs in the inbox transaction, with what `prepare` returned.

The inbox still makes the **database** side effects happen once per consumer group. The external call is not covered:

- It repeats on every redelivery, duplicates included, so it must be a read or otherwise safe to repeat.
- `handle` must re-check the state it depends on, because another delivery may have changed it since `prepare`. In #10 that's the `WHERE status = 'SUBMITTED'` guard.

## Amendment (2026-12-24, #71): consumers wait out an outage of their own database

A failed event was retried 5 times and then dead-lettered, whatever the cause. That is right when the event is at fault, and wrong when the database is down: every event that arrives would fail the same way, good ones included, and need a re-drive by hand.

After a failure, the platform now asks the service's database a query that has nothing to do with the event (`SELECT 1`):

- **No answer:** an outage. The event waits and is tried again until the database is back, however long that takes. Blocking the partition costs nothing, because every event behind it needs the same database.
- **An answer:** the failure counts as one of the event's 5 attempts. So an event that breaks its own connection every time still ends in the DLT.

We ask the database rather than read the error's SQLSTATE, because an event that breaks its connection reports the same codes as an outage. We rejected a time limit on the wait: an outage longer than the limit would dead-letter good events again.

The limits:

- An outage must end within the topics' retention (7 days), or waiting events are lost. It alerts at once and then daily.
- A database that answers `SELECT 1` but refuses writes (a full disk, a read-only replica) counts as healthy, so its events are dead-lettered.
- Only the service's own database is covered. For another system being down, see the next amendment.

## Amendment (2026-12-28): work that waits for an external system steps out of the queue

An event whose external call failed was dead-lettered after 5 attempts. An hour's outage of the Identity Registry left every application submitted in it stuck until someone re-drove its event.

Now `prepare` reports "no answer" instead of throwing. The event is done, the application stays Submitted, and a job in kyc-service asks again every few minutes until there is an answer. It alerts when one has waited 24 hours.

Waiting on the topic, as for the database, would be wrong here. An external system has no `SELECT 1`, so one application it always fails for looks like an outage, and would block everyone behind it forever. We rejected a circuit breaker on the queue for the same reason: while one event blocks, the breaker sees only that event's failures.

This works because the applications don't depend on each other, so their order doesn't matter, and because the aggregate's own status says what is unfinished. An event without both still goes to the DLT.

## Amendment (2026-12-29): a lost slot is ours to notice

Slot lag was only a metric. In a failure drill Postgres dropped the WAL a stopped connector needed, and no event left any service again, while Debezium retried forever and reported `RUNNING` and every service was healthy.

Each publishing service now checks its own slot every minute and alerts when it falls behind or is lost. The connectors use `snapshot.mode=when_needed`, so dropping the dead slot is enough: the connector finds its position gone and publishes the outbox again. A person does it with a script, within the outbox's 7 days (`infra/README.md`).

We rejected letting a service drop the slot itself. That needs replication rights the services don't have, and dropping a slot that still works loses events.
