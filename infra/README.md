# Local infrastructure

```sh
cp infra/.env.example infra/.env
docker compose -f infra/compose.yaml up -d --wait
```

| Service | Host address | Notes |
|---|---|---|
| Postgres 18 | `localhost:5432` | Databases `kyc`, `wallet`, `notification`; roles `<db>_migrator`, `<db>_app`, `<db>_debezium` |
| Kafka (KRaft) | `localhost:9094` | `kafka:9092` inside the compose network |
| Kafka Connect + Debezium | `http://localhost:9083` | No connectors registered yet |
| Keycloak | `http://localhost:9080` | Admin console: `admin` / `KEYCLOAK_ADMIN_PASSWORD` |
| Grafana | `http://localhost:3000` | Tempo, Loki and Prometheus are preconfigured |
| OTLP | `localhost:4317` (gRPC), `localhost:4318` (HTTP) | |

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
