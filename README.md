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

1. Start the infrastructure, then the services, each in its own terminal:

   ```sh
   cp infra/.env.example infra/.env
   docker compose -f infra/compose.yaml up -d --wait
   ./gradlew :services:kyc-service:bootRun
   ./gradlew :services:wallet-service:bootRun
   ./gradlew :services:notification-service:bootRun
   ./gradlew :services:payment-service:bootRun
   ./gradlew :services:reporting-service:bootRun
   ./gradlew :services:gateway-service:bootRun
   ```

   `up --wait` may stop with `container flowpay-temporal-namespace-1 exited (0)`. That is not a failure: see [infra/README.md](infra/README.md).

   The gateway puts every service behind <http://localhost:8080/api> (ADR-0015), and every Bruno request goes through it. A browser logs in at <http://localhost:8080/oauth2/authorization/keycloak> and keeps only a session cookie; there is no web app yet, so it lands on a 404. Card top-ups also need Stripe's test mode: [stripe-local.md](services/payment-service/docs/stripe-local.md).

   If your Keycloak container is older than the gateway, recreate it once, so that it gets the gateway's client: `docker compose -f infra/compose.yaml up -d --force-recreate keycloak`. Customers registered in it may be lost.

   The services never migrate their own database: `up` runs the `migrate-*` jobs first, as `<svc>_migrator`. After adding a migration, apply it with `docker compose -f infra/compose.yaml run --rm migrate-kyc` (or `migrate-wallet`, `migrate-notification`, `migrate-payment`, `migrate-reporting`) before restarting the service.

2. Open the [`bruno/`](bruno) collection in Bruno and select the `local` environment.
3. In the collection's Auth tab, click **Get Access Token**. On Keycloak's login page, click **Register** and create a new Customer (any email; no verification email is sent).
4. Run the **Onboarding** folder in order:
   1. **Submit KYC**: 201 `SUBMITTED`. Each run uses a fresh PAN that the simulator verifies. The PAN rules for rejections and outages are in the folder's docs.
   2. **Current KYC application**: `VERIFIED` within about a second.
   3. **My Wallet**: 200 with a Handle such as `lucky.comet.04217@flowpay`.
   4. **Notifications**: "Your Wallet is ready. Your Handle is …" and "Your identity is verified."
5. Follow the trace in Grafana (<http://localhost:3000>):
   - **Explore → Tempo → Search**, service `kyc-service`, span name `http post /v1/kyc/applications`. The trace runs from the gateway through `kyc-service`'s verification, `wallet-service` and `notification-service`. Each hop continues the trace from the `traceparent` that the outbox row carries through Debezium. Search can take a minute to list a fresh trace; opening it by ID works at once.
   - Copy its trace ID, then **Explore → Loki**: `{service_name=~"kyc-service|wallet-service|notification-service"} | trace_id="<trace id>"` lists every log line of that onboarding.

## Demo: P2P money end to end (M2)

Customer A funds their Wallet and sends money to Customer B by Handle. Both see it in Activity and Notifications, every refusal has its code, and one trace follows the Transfer from wallet-service to notification-service.

```text
Bruno ──POST /v1/transfers──▶ wallet-service ──TransferCompleted──▶ notification-service
         (A → B's Handle)     Ledger: A −₹100, B +₹100              "You sent …" (A), "You received …" (B)
                              span: flowpay.transfer.id
```

Start everything as in the M1 demo (steps 1 and 2) and onboard Customer A (steps 3 and 4). Run **Top-ups** to give A money, then the **Money** folder in order. Limits are the smaller local ones. The Bruno Runner runs it in one go. Its docs list every request and the answer each one expects.

1. **Sign in B and C, once.** Folders **1. Customer B signs up** and **2. Customer C signs up and fills up** each have their own OAuth2 config. In each one's Auth tab, click **Get Access Token** and **Register** a new Customer. Bruno keeps three tokens apart (A on the collection, B and C on their folders). `prompt=login` makes Keycloak ask every time, so it never signs you back in as the last Customer.
2. **B and C get Wallets.** C is then filled by card up to the ₹10,000 Balance Cap, and another ₹100 is declined: `WALLET_FUNDING_LIMIT_EXCEEDED` within 24 hours of filling C, `WALLET_BALANCE_CAP_EXCEEDED` after that. Being full is a stable state, so C can never receive.
3. **A sends** (folder 3): send ₹100 to B, and send it again with the same `Idempotency-Key`. The answer is replayed (`Idempotent-Replayed: true`) and the money moves once.
4. **A is refused** (folder 4): every refusal, none of which moves money:

   | Request | Answer |
   |---|---|
   | ₹5,000.01, above the Transfer Maximum | 422 `WALLET_TRANSFER_MAXIMUM_EXCEEDED`, with `limitValue` |
   | a paisa more than A holds | 422 `WALLET_INSUFFICIENT_MAIN_BALANCE` |
   | ₹1 to C, who is full | 422 `WALLET_RECIPIENT_CANNOT_RECEIVE`, never C's precise reason |
   | an unknown Handle; A's own Handle | 404 `WALLET_HANDLE_NOT_FOUND`; 422 `WALLET_SELF_TRANSFER` |
   | zero, three decimals, USD | 422 `VALIDATION_FAILED` |
   | no `Idempotency-Key` | 400 `IDEMPOTENCY_KEY_MISSING` |

5. **A checks Activity** (folder 5): A's **Activity** shows the ₹100 and the Declined Transfers, and A's **Notifications** have "sent" and "declined". Activity then pages 2 at a time: page 2, read through page 1's `nextCursor`, is older and repeats nothing, a forged cursor is 422 `VALIDATION_FAILED`, and the month totals count the ₹100 that went out.
6. **B receives** (folder 6): B's balance grew by ₹100. B reads the Transfer as `RECEIVED` and gets "You received ₹100.00 from …". A's Declined Transfer to B is a 404 for B and is not in B's Activity.
7. **C, a stranger** (folder 7): C can't read A's Transfer (404), and A's Declined ₹1 is not in C's Activity.
8. **Prove the trace** (folder 8): finds the ₹100 Transfer's trace in Tempo by its ID and checks it has spans from wallet-service and notification-service. Then it finds that trace's log lines in Loki, from both services. By hand in Grafana:
   - **Explore → Tempo → TraceQL**: `{ span.flowpay.transfer.id = "<transferId>" }`. The response carries no `traceId`, on purpose: the Transfer's ID is what finds it.
   - **Explore → Loki**: `{service_name=~"wallet-service|notification-service"} | trace_id="<trace id>"`.

Tests compare against values read just before, never totals, so the folder passes on every run (each run uses ₹100 of A's ₹10,000 daily Outflow Limit). Not in Bruno: the Outflow and Inflow Limits, and frozen or closed Wallets. A 24-hour window can't be tripped on real time without locking the Customer for a day, and M2 has no way to freeze or close a Wallet. wallet-service's integration tests cover both with a controlled clock.

The local infrastructure stack (Docker Compose) is described in [infra/README.md](infra/README.md). Bounded contexts are mapped in [CONTEXT-MAP.md](CONTEXT-MAP.md); architecture decisions are in [docs/adr](docs/adr).
