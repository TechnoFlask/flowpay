# Local infrastructure

```sh
cp infra/.env.example infra/.env
docker compose -f infra/compose.yaml up -d --wait
```

`--wait` may stop early with `container flowpay-temporal-namespace-1 exited (0)`, or the same for `connector-init`, `migrate-notification` or `migrate-reporting`. That is not a failure. These are setup jobs that do their work and stop, but no other container waits for them, so Compose gives up waiting when one stops. The rest keeps starting. Before you start the services, check that the long-running containers are up:

```sh
docker compose -f infra/compose.yaml ps -a
```

The setup jobs (`migrate-*`, `topic-init`, `connector-init`, `temporal-schema`, `temporal-namespace`) should show `Exited (0)`. Any other exit code is a real failure: read it with `docker compose -f infra/compose.yaml logs <job>`.

| Service | Host address | Notes |
|---|---|---|
| Postgres 18 | `localhost:5432` | Databases `kyc`, `wallet`, `notification`, `payment`, `reporting`; roles `<db>_migrator`, `<db>_app`, and `<db>_debezium` for services with an outbox (not `notification` or `reporting`). Temporal's `temporal` and `temporal_visibility`, owned by role `temporal` |
| Kafka (KRaft) | `localhost:9094` | `kafka:9092` inside the compose network |
| Kafka Connect + Debezium | `http://localhost:9083` | Connectors `kyc-outbox`, `wallet-outbox`, `payment-outbox` |
| Temporal | `127.0.0.1:7233` (gRPC) | `temporal:7233` inside the compose network; namespace `default`. Loopback only: clients are not authenticated |
| Temporal UI | `http://localhost:9233` | Workflows, their histories and the workers polling each task queue |
| Keycloak | `http://localhost:9080` | Admin console: `admin` / `KEYCLOAK_ADMIN_PASSWORD` |
| Grafana | `http://localhost:3000` | Tempo, Loki and Prometheus are preconfigured; dashboard FlowPay → Outbox relay |
| OTLP | `localhost:4317` (gRPC), `localhost:4318` (HTTP) | |

## Temporal (ADR-0013)

On `up`, `temporal-schema` creates or upgrades Temporal's tables with Temporal's own schema tool (`temporal/setup-schema.sh`), the server starts, then `temporal-namespace` registers the `default` namespace. Both jobs are safe to re-run.

The server and UI publish their ports on `127.0.0.1` only. Workers and clients connect without mTLS and Temporal's Authorizer is off, so anyone who reaches port 7233 could call any activity; the network boundary is the only guard locally.

The init script that creates the databases and roles runs only on an empty `postgres-data` volume. A volume created before Temporal, payment-service and reporting-service were added lacks them: recreate it with `docker compose -f infra/compose.yaml down -v` (this deletes all local data).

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

Each publishing service reports its slot's lag as `flowpay.outbox.replication.slot.lag` (bytes) while it runs. A lag that keeps growing means a connector has stopped; at `max_slot_wal_keep_size` (4 GB) Postgres invalidates the slot. The service checks its slot every minute and logs an `ALERT`, then one per 24 hours while it lasts:

- **Falling behind** (more than 1 GB waits): the connector is down or stuck. Get it running and it catches up by itself.
- **Lost**: Postgres has dropped WAL the connector still needed. No event leaves the service until the slot is repaired, though Debezium keeps retrying and reports `RUNNING`. Money is not affected, but notifications stop and new Customers get no Wallet.

To repair a lost slot, once Kafka Connect is up:

```sh
infra/debezium/repair-lost-slot.sh wallet   # or kyc, payment
```

It drops the dead slot and restarts the connector, which sees that its position is gone and takes a new snapshot (`snapshot.mode=when_needed`). Do it before the outbox's 7 days are over.

Outbox rows are kept for `flowpay.outbox.retention` (7 days), then deleted by the service itself every 5 hours (`flowpay.outbox.purge-interval`), starting a minute after it starts so frequent restarts don't postpone it; one instance purges at a time (an advisory lock). Within that window, nothing is lost if a slot is invalidated or Kafka Connect's offsets are wiped: the connector's snapshot republishes the retained rows, and consumers' inboxes drop the ones they already processed. Older events are gone from the database and survive only on their topics.

## Event consumers (ADR-0002, ADR-0011)

A service consumes with a `@KafkaListener` that hands each record to an `EventDispatcher` from the platform. Per record:

- A `ce_type` the dispatcher has no handler for is skipped: a topic carries every event of its aggregate.
- Otherwise the event is recorded in the service's `inbox` under the listener's consumer group, and the handler runs, in one transaction. A duplicate (redelivery, re-emit, re-drive) finds its inbox row and is skipped.
- Bad CloudEvents headers, an unknown `ce_eventversion` of a handled type, and a payload that does not deserialize or validate go to `<topic>.DLT` at once.
- Any other failure is retried in place, 5 attempts in all with backoff from 1s to 10s, then goes to the DLT. Retries keep one aggregate's events in order; until the record is dead-lettered they hold up every partition the listener's consumer thread reads.
- While the service's own database is down, no attempt counts. After each failure the platform asks the database a query of its own (`SELECT 1`); without an answer, the record waits and is tried again every 10s for as long as it takes, and nothing is dead-lettered. One `ALERT` when the outage is noticed, one per 24 hours while it lasts, and a log line when it is over. Bring the database back within the topics' 7 days, or waiting events are lost.
- Every dead letter logs an `ALERT` with the event's id and type, the consumer group and the kind of failure. The DLT keeps it for 7 days, so re-drive it within that.

Each consumed record gets a consumer span that continues the producer's trace from `traceparent`.

Inbox rows are kept for `flowpay.inbox.retention` (14 days), then purged like the outbox, every 5 hours (`flowpay.inbox.purge-interval`). That outlasts the topics' 7 days plus the DLTs' 7 days, so an event that comes back late is still recognised.

### Re-driving a DLT

Fix the cause first: a record that fails again goes back to the DLT. Then:

```sh
infra/kafka/redrive-dlt.sh flowpay.kyc.application.DLT --dry-run
infra/kafka/redrive-dlt.sh flowpay.kyc.application.DLT
```

The DLT's records go back to their original topic with their key, value and CloudEvents headers. Spring Kafka's `kafka_dlt-*` headers, which say which consumer group failed and why, are listed by the dry run and then dropped. Each run continues where the last stopped (consumer group `flowpay-dlt-redrive`). A DLT is shared by the topic's consumer groups and the re-driven record reaches all of them; those that already processed it skip it by their inbox.

## Keycloak

Realm `flowpay`, imported from `keycloak/flowpay-realm.json`. Self-registered users get the `customer` role. The staff roles `ops` and `admin` are assigned manually, in the realm export only: no API creates staff or grants their roles. `admin` sits beside `ops`, not above it.
Access tokens are signed with ES256 only (ADR-0009); services reject any other algorithm.
They also reject a token without the audience `flowpay-api`, which a mapper on each client adds. A new client that calls our API needs that mapper too.

Sign-up rules, all in the realm file: a password has 10 to 64 characters, doesn't contain the email and isn't in `keycloak/common-passwords.txt` (lower case, one per line; capitals are ignored when comparing); first and last names are letters, spaces, hyphens, apostrophes and dots, at most 50 characters.

The login pages' look is in `keycloak/themes/flowpay/login`, on top of Keycloak's own `keycloak.v2` theme: `template.ftl` is the frame around every page, `theme.properties` gives Keycloak's pages our class names, and `messages` holds the wording. Its colours are copied from the web app's `src/styles.css`. In development a change shows on the next reload.

Seeded users:

| User | Password | Roles |
|---|---|---|
| `customer@flowpay.local` | `flowpay-customer` | `customer` |
| `ops@flowpay.local` | `flowpay-ops` | `ops` |
| `admin@flowpay.local` | `flowpay-admin` | `admin` |

Five wrong passwords in a row lock an account for a minute, and so does each further one; every five more add a minute, up to 15. Two within a second lock it at once. The login page answers as for a wrong password, even to the right one, and logins that already exist go on. The lock ends by itself, because anyone who knows an email can cause it. To end one early: admin console, Users, the user, turn off **Temporarily locked**.

Bruno: OAuth 2.0, Authorization Code with PKCE (SHA-256), client `flowpay-bruno` (public, no secret),
callback URL `https://oauth.usebruno.com/callback`, authorization URL
`http://localhost:9080/realms/flowpay/protocol/openid-connect/auth`, token URL
`http://localhost:9080/realms/flowpay/protocol/openid-connect/token`.

Browsers log in through gateway-service, client `flowpay-gateway` (ADR-0015): <http://localhost:8080/oauth2/authorization/keycloak>. Its secret is `GATEWAY_CLIENT_SECRET`, `gateway_client` unless set. Keycloak takes it from `infra/.env` when it imports the realm, and gateway-service from its own environment, so both must have the same value. Its redirect address is `http://localhost:8080`; a deployment needs its own secret and address.

## Changing setup files

- `postgres/init/` runs only against an empty data volume. After editing it: `docker compose -f infra/compose.yaml down -v`.
- The realm is imported only if it does not exist yet. After editing the export: `docker compose -f infra/compose.yaml up -d --force-recreate keycloak`.
- New Kafka topics go in `kafka/topics.txt`; the broker never auto-creates them.
- Dashboards in `grafana/dashboards/` are provisioned on start. After editing one: `docker compose -f infra/compose.yaml restart lgtm`.
