# Local infrastructure

```sh
cp infra/.env.example infra/.env
docker compose -f infra/compose.yaml up -d --wait
```

| Service | Host address | Notes |
|---|---|---|
| Postgres 18 | `localhost:5432` | Databases `kyc`, `wallet`, `notification`; roles `<db>_migrator`, `<db>_app`, `<db>_debezium` |
| Kafka (KRaft) | `localhost:9094` | `kafka:9092` inside the compose network |
| Kafka Connect + Debezium | `http://localhost:9083` | Connectors `kyc-outbox`, `wallet-outbox` |
| Keycloak | `http://localhost:9080` | Admin console: `admin` / `KEYCLOAK_ADMIN_PASSWORD` |
| Grafana | `http://localhost:3000` | Tempo, Loki and Prometheus are preconfigured; dashboard FlowPay → Outbox relay |
| OTLP | `localhost:4317` (gRPC), `localhost:4318` (HTTP) | |

## Outbox relay (ADR-0002)

On `up`, the `migrate-*` steps apply each service's Flyway migrations as `<svc>_migrator`, then `connector-init` registers one Debezium connector per file in `debezium/`.
Connectors never create publications (`publication.autocreate.mode=disabled`), so the migrations must run first; Debezium creates its replication slot (`<svc>_outbox_slot`) itself.

Each outbox row becomes a record on `flowpay.<svc>.<aggregate_type>`, keyed by the aggregate ID, with a JSON value and CloudEvents binary-mode headers:

| Header | From |
|---|---|
| `ce_id` | `outbox.id` |
| `ce_type` | `outbox.type` |
| `ce_eventversion` | `outbox.event_version` |
| `ce_time` | `outbox.occurred_at` |
| `ce_subject` | `outbox.aggregate_id` |
| `ce_specversion` | `outbox.spec_version` (always `1.0`) |
| `ce_source` | `/flowpay/<svc>`, fixed in the connector |
| `traceparent` | `outbox.traceparent`, the producer's W3C trace context |
| `content-type` | `application/json` |

Connector passwords stay out of the JSON files: `${env:...}` is resolved by the Connect worker from its environment.
Re-run registration after editing a connector config: `docker compose -f infra/compose.yaml up connector-init`.

WAL is per server, so a quiet outbox would otherwise pin every other database's WAL. Every 10s each connector replaces the single row in its database's `debezium_heartbeat` table and sends a record to `__debezium-heartbeat.flowpay.<svc>`; delivering that record lets Debezium confirm its slot position. Heartbeat rows never reach the event topics.

Each publishing service reports its slot's lag as `flowpay.outbox.replication.slot.lag` (bytes) while it runs. A lag that keeps growing means a connector has stopped; at `max_slot_wal_keep_size` Postgres invalidates the slot and the connector must resnapshot.

Outbox rows are kept for `flowpay.outbox.retention` (7 days), then deleted hourly by the service itself; one instance purges at a time (an advisory lock). Within that window, nothing is lost if a slot is invalidated or Kafka Connect's offsets are wiped: the connector's snapshot republishes the retained rows, and consumers' inboxes drop the ones they already processed. Older events are gone from the database and survive only on their topics.

## Keycloak

Realm `flowpay`, imported from `keycloak/flowpay-realm.json`. Self-registered users get the `customer` role; `ops` is assigned manually.
Access tokens are signed with ES256 only (ADR-0009); services reject any other algorithm.

Seeded users:

| User | Password | Roles |
|---|---|---|
| `customer@flowpay.local` | `customer` | `customer` |
| `ops@flowpay.local` | `ops` | `ops` |

Bruno: OAuth 2.0, Authorization Code with PKCE (SHA-256), client `flowpay-bruno` (public, no secret),
callback URL `https://oauth.usebruno.com/callback`, authorization URL
`http://localhost:9080/realms/flowpay/protocol/openid-connect/auth`, token URL
`http://localhost:9080/realms/flowpay/protocol/openid-connect/token`.

## Changing setup files

- `postgres/init/` runs only against an empty data volume. After editing it: `docker compose -f infra/compose.yaml down -v`.
- The realm is imported only if it does not exist yet. After editing the export: `docker compose -f infra/compose.yaml up -d --force-recreate keycloak`.
- New Kafka topics go in `kafka/topics.txt`; the broker never auto-creates them.
- Dashboards in `grafana/dashboards/` are provisioned on start. After editing one: `docker compose -f infra/compose.yaml restart lgtm`.
