# FlowPay

[![CI](https://github.com/TechnoFlask/flowpay/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/TechnoFlask/flowpay/actions/workflows/ci.yml)

## Build

Requires JDK 25 (Temurin) and a running Docker: jOOQ classes are generated from each service's Flyway migrations applied to a throwaway Postgres container (ADR-0008).

```sh
./gradlew build
```

## Demo: onboarding end to end (M1)

A new Customer registers, submits KYC, and gets a Wallet and a "Wallet ready" Notification. The flow crosses three services through Debezium and Kafka, and shows up as one trace.

```text
Bruno ──POST /v1/kyc/applications──▶ kyc-service ──KycApplicationSubmitted──▶ kyc-service (Identity Registry simulator)
                                                                                    │ KycVerified
                                          ┌─────────────────────────────────────────┴───────────────┐
                                          ▼                                                         ▼
                                    wallet-service ──WalletProvisioned──▶ notification-service ◀────┘
```

1. Start the infrastructure, then the three services, each in its own terminal:

   ```sh
   cp infra/.env.example infra/.env
   docker compose -f infra/compose.yaml up -d --wait
   ./gradlew :services:kyc-service:bootRun
   ./gradlew :services:wallet-service:bootRun
   ./gradlew :services:notification-service:bootRun
   ```

   The services never migrate their own database: `up` runs the `migrate-*` jobs first, as `<svc>_migrator`. After adding a migration, apply it with `docker compose -f infra/compose.yaml run --rm migrate-kyc` (or `migrate-wallet`, `migrate-notification`) before restarting the service.

2. Open the [`bruno/`](bruno) collection in Bruno and select the `local` environment.
3. In the collection's Auth tab, click **Get Access Token**. On Keycloak's login page, click **Register** and create a new Customer (any email; no verification email is sent).
4. Run the **Onboarding** folder in order:
   1. **Submit KYC**: 201 `SUBMITTED`. Each run uses a fresh PAN that the simulator verifies. The PAN rules for rejections and outages are in the folder's docs.
   2. **Current KYC application**: `VERIFIED` within about a second.
   3. **My Wallet**: 200 with a Handle such as `lucky.comet.04217@flowpay`.
   4. **Notifications**: "Your Wallet is ready. Your Handle is …" and "Your identity is verified."
5. Run the **Money** folder:
   1. **Fund my Wallet (dev)**: 201 `COMPLETED`, ₹500.00 from nowhere. This endpoint exists only under wallet-service's `dev` profile, which `bootRun` turns on (`local,dev`).
   2. **My Wallet** again: `mainBalance` is now `500.00`, and **Notifications** has "₹500.00 was added to your Wallet."
6. Follow the trace in Grafana (<http://localhost:3000>):
   - **Explore → Tempo → Search**, service `kyc-service`, span name `http post /v1/kyc/applications`. The trace runs from the HTTP request through `kyc-service`'s verification, `wallet-service` and `notification-service`. Each hop continues the trace from the `traceparent` that the outbox row carries through Debezium. Search can take a minute to list a fresh trace; opening it by ID works at once.
   - Copy its trace ID, then **Explore → Loki**: `{service_name=~"kyc-service|wallet-service|notification-service"} | trace_id="<trace id>"` lists every log line of that onboarding.

The local infrastructure stack (Docker Compose) is described in [infra/README.md](infra/README.md). Bounded contexts are mapped in [CONTEXT-MAP.md](CONTEXT-MAP.md); architecture decisions are in [docs/adr](docs/adr).
