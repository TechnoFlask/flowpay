# Whole-project code review: 2026-11-27

**Target:** `m4/e2e` @ c83ba30, which holds everything through M4. `origin/main` (3086a19) has the dependabot merge, which the stack lacks.

**Method:** six parallel reviewers, one per slice: libs, wallet, the payment workflows, payment web/Stripe, kyc/notification/reporting, and infra/deploy. I then re-read the code behind every item marked **✔ verified**. The others are the reviewer's reading, marked **○ reviewer**. Nothing was run and nothing was changed.

**Raw per-slice notes:** `2026-11-27-raw-findings.md` (same folder).

## Headline

The ledger's core held up under attack: double-entry, lock order, limit races, the funding state machine, idempotency, dispute math and `Money`. So did the outbox, inbox, `@Idempotent`, webhook signatures, top-up dedup, the kyc state machine and the reporting idempotency. No reviewer found a way to corrupt balances.

The real problems are at the **edges**:
1. The top-up workflow's forward path has no failure handling. A card can be charged and nothing credits or refunds it.
2. Nothing alerts. "Alert" is promised in ADRs 0006, 0007 and 0013, but no alert rules exist, invariant breaches aren't marked, and the ledger reconciliation was never built.
3. Outages turn into dead letters or 500s (#71 and its family).
4. The repo is laptop-shaped: the realm, the ports, the profiles, health, provisioning.

IDs (R1…) are for triage. **D** = needs your decision first (a design question or ADR deviation), not just a fix.

---

## Tier 1: money paths (fix first)

**R1 ✔ A non-retryable wallet failure after the charge fails the whole workflow.** `TopUpWorkflowImpl.java:142-147`
- `wallet.fundWallet(...)` isn't guarded. `FundingNotFound`/`FundingCancelled` arrive as an `ActivityFailure`, which propagates out of `run()`, so the workflow fails.
- Result: the card is charged, the row stays PAID, the Funding stays PENDING. No refund, no alert.
- `WalletActivityFailures.java:3-7` promises "the workflow refunds if the card was charged, and alerts". Nothing in the workflows references it.
- The same unguarded pattern applies to `topUps.paid/funded/awaitPayment` (a `TopUpStateConflict`).
- Low likelihood (needs a broken invariant), maximal blast radius. Untested.

**R2 ○ A Stripe rejection while the payment is pending ends the workflow with the PaymentIntent still payable.** `PaymentSettlement.java:82-100`
- `cancelPaymentIntent`/`paymentStatus` can throw `PaymentGatewayRejected`, for example after a key rotation (`StripeCalls` maps auth errors to "rejected").
- The workflow fails while the client_secret is out. The Customer pays, the success webhook hits a closed workflow, and the money is never credited or refunded.
- Same family: a non-retryable `createPaymentIntent` other than the rejected one (`:230`), or an `openFunding` failure, leaks the Funding reservation, and the POST says `StillWorking` forever.
- **Fix for R1 and R2 together:** one forward-path failure handler. Compensate, mark the row FAILED or hold it for an operator, and alert. Never end while the PaymentIntent can still succeed.

**R3 ○ Activity retries are unlimited and silent.** `ActivityStubs.java:15-31`
- There is no attempt alert, no `ScheduleToStart` and no `ScheduleToClose`. ADR-0013:14 says "alerted when they persist".
- A poison bug in FundWallet retries every 60 s forever, with the card charged, and nobody knows.
- Fix: an interceptor that alerts above N attempts, plus bounds on the critical activities.

**R4 ✔ D: a dispute on a REFUND_FAILED top-up never settles.** `DisputeWorkflowImpl.java:334-336`
- `isSettled` = final or REFUNDED. REFUND_FAILED isn't final, so the workflow loops hourly and never records WON or LOST.
- The REFUND_FAILED branches in `DisputeAlerts` (:57-60, :111-115) are unreachable. The operator never sees the warning not to pay by hand, so the Customer can be paid twice.
- **Decide:** is REFUND_FAILED "settled" for a dispute?

**R5 ○ Dispute alerts give money advice from a snapshot that can be weeks old.** `DisputeWorkflowImpl.java:101, 284-288`
- The TopUpView is read once. A REFUNDED that later becomes REFUND_FAILED still gets "nothing owed either way".
- Fix: re-read before `closed()`.

**R6 ✔ PENDING Fundings never expire.** Wallet M2.
- An orphaned workflow (terminated in the UI: R30, or a bug) reserves Balance Cap room forever. wallet-service has no sweeper and no ops cancel.
- Fix: an alert on PENDING older than N hours, plus an ops cancel.

**R7 ○ Smaller money edges:**
- **Dispute total per Funding is unbounded.** Each hold is checked only against its own Funding amount (`HoldForDispute.java:113`).
- **`!= DECLINED` counts as funded.** `TopUpWorkflowImpl.java:143`; prefer `== COMPLETED` with a throwing default.
- **IllegalArgumentException becomes non-retryable.** The wallet adapters turn *any* IllegalArgumentException into non-retryable `INVALID_*_REQUEST`, including invariant bugs (`FundingActivitiesAdapter.java:67`).
- **Duplicate events raise false pages.** A late or duplicate success event past FUNDED raises a false CONTRADICTS page (`HandlePaymentEvent.java:58`). A late `created` after a dispute closed does the same (`DisputeWorkflowImpl.java:160-170`).

## Tier 2: security and privacy

**R8 ✔ D: client_secret is stored in Temporal history.**
- It is the activity result (`PaymentActivitiesImpl:39`) and in `StartOutcome` (the Update result). There is no PayloadCodec.
- This contradicts CONTEXT.md:76 and schema.md:9 ("never stores it").
- The Temporal frontend is unauthenticated (compose comment), so anyone with UI/DB access can read the secret for every open top-up.
- **Decide:** fetch it from Stripe on demand / an encrypting codec / amend the docs.

**R9 ✔ The Keycloak realm is dev-only but is the only realm.** `infra/keycloak/flowpay-realm.json`
- Seeded `ops@`/`admin@` users have password = username (`:75-91`), `temporary:false`.
- `registrationAllowed: true`; no brute-force protection, password policy or `sslRequired`.
- The Bruno redirect URI points at a third-party host.
- `start-dev` with H2 state.
- Fix: split into a dev realm and a deploy bootstrap (no users, no Bruno client).

**R10 ○ Compose publishes management surfaces on all interfaces.**
- Postgres superuser `postgres`/`postgres`, plaintext Kafka, the Connect REST API (unauthenticated, with `EnvVarConfigProvider`: anyone can create a connector that reads secrets), Keycloak, and Grafana (the lgtm image defaults to anonymous Admin).
- Only Temporal is loopback-bound. Fix: `127.0.0.1:` for all of them.

**R11 ✔ D: reporting's admin summary has no use-case policy and no Permit audit.**
- `ReadSummary` never calls `Authorizer` (no Authorizer use in reporting main), and `Action` has no admin action.
- ADR-0010:22-24 says admin is "guarded twice exactly as ops" and every staff Permit is logged.
- The decision log's I-35.2 justifies this with "as for ops", but the ops use cases *do* call `authorizer.enforce`.
- **Decide:** add `Action.VIEW_SUMMARY`, or amend ADR-0010.

**R12 ✔ D: the Transfer note is free text in events, against "payloads never carry PII".** Two reviewers found it.
- The note travels in `TransferCompleted` to the outbox, Kafka, the DLT and notification (stored forever there).
- **Decide:** drop it from the event / amend the contract, with retention.

**R13 ○ Unauthenticated webhooks buffer an unbounded body** as a `String` before the HMAC check, and log every refusal at warn. `POST /v1/top-ups` has no per-customer rate limit and holds a Tomcat thread up to 10 s (start-wait), so it can starve the webhooks. The gateway may absorb part of this.

**R14 ○ kyc deploy hazards:**
- Dev crypto keys live in the shipped jar under `local`.
- `SimulatedIdentityRegistry` is wired unconditionally, with magic PAN rules.
- Nothing guards against an HMAC key change. A different key means one PAN can be verified for two Customers silently (`panVerifiedElsewhere` ignores the key id).
- Evidence PII is kept forever (purge deferred).

**R15 ○ Smaller:**
- **No JWT audience check.** It will matter once the gateway adds clients.
- **`StripeProperties` leaks secrets.** It is a record, so its `toString` prints the keys.
- **Unused client IP in authz.** `Environment.clientIp` is collected but never read, and an IP is personal data.
- **Weak `Pan.toString` mask.** It shows 5 of the 10 characters.
- **Header echo.** The header-parse exception echoes an untrusted value into logs and the DLT.
- **Stripe `apiBase` overridable.** It can be overridden by env in any profile.

## Tier 3: outages and operability

**R16 ✔ #71: facts for your design.**
- One flat policy: 5 attempts, 1+2+4+8 = 15 s, then the DLT. Every non-constraint DB failure is retryable but gets the same budget.
- New facts:
  - **A redrive tool already exists.** `infra/kafka/redrive-dlt.sh` + `RedriveDlt.java`, since a67f1e4. The issue says "there is no tool", so reconcile the issue text. The tool runs only through `docker compose` and appends to the tail of the topic, so a redriven event can land after newer events for the same aggregate.
  - **kyc has a user-visible dead end.** A dead-lettered verification leaves the application SUBMITTED forever, and `uq_kyc_application_open_customer` then refuses every resubmit with 409.
  - **No DLT-depth alert anywhere.**

**R17 ✔ Nothing alerts.**
- No Grafana alert rules exist.
- INVARIANT_BREACH and deadlocks are logged without the `Alerts.ALERT` marker (`DatabaseFailureAnswers.java:92-108`).
- **The ledger reconciliation job was never built.** The `ledger_discrepancy` table, its grants and its registry entries exist; the writer, metric and rule don't.
- The reconciliation dead man's switch is NaN until its first run, so "fires above 2" never fires on a schedule that never ran.
- `ReplicationSlotLag` reports NaN for a missing slot and measures `confirmed_flush_lsn`, not `restart_lsn`.

**R18 ○ Outages answer 500, not 503 `TEMPORARILY_UNAVAILABLE`.**
- **DB down:** a connection failure or pool timeout on any HTTP path gives 500 at ERROR level (only 55P03/40P01 map to 503).
- **Temporal down:** POST /v1/top-ups gives 500.
- **Temporal query fails:** GET /v1/top-ups/{id} returns 200 with `clientSecret: null`, which looks the same as "nothing to pay". There is no query timeout.

**R19 ○ Fail-open startup.**
- Missing Stripe secrets only log a warning, so the service is "healthy" while every top-up FAILs.
- No guard checks the schema version: a service starts on an unmigrated DB.
- **e2e already does this (✔).** notification-service in `compose.e2e.yaml` doesn't depend on `migrate-notification`, and no e2e test asserts anything notification does.

**R20 ○ Health is undefined.**
- No `management.*` config exists. Readiness is UP whenever the context is up. There is no Kafka or Temporal indicator, no container healthcheck, and the e2e waits on the overall endpoint.
- The overall-DOWN-vs-readiness-UP you saw: overall aggregates `db`/`diskSpace`, readiness checks neither. Details are hidden, so the cause needs `show-details` once.

**R21 ○ D: ops manual settlement leaves no durable who/when/reference.** It is in logs only.

## Tier 4: deploy readiness (besides the gateway)

**Config**
- There is no prod profile. `flowpay-platform.yml` hard-codes the `localhost:9080` issuer and sampling 1.0 for every profile, and imported config beats a service's `application.yml`, so only env vars can override it. OTLP is on only in local/docker.
- The Dockerfile bakes in `SPRING_PROFILES_ACTIVE=docker` (compose hostnames).

**Profile guards**
- The short-window and small-limit guards check only the profile name. `docker,e2e` with a live Stripe key would cancel real payments after 15 s.
- The `dev` profile is referenced nowhere (bootRun still sets it). The README's "fund ₹500 (dev)" and ADR-0001's dev trigger are stale.

**Connections** (`max_connections` 200, about 197 usable)

| Component | Connections |
|---|---|
| App pools: 5 services × Hikari default 10 (nothing configured) | 50 per replica set |
| Debezium | 9 |
| Temporal | 64 observed; up to about 120 in theory |

| Replicas per service | Total | Fits in 197? |
|---|---|---|
| 1 | 123 | yes |
| 2 | 173 (229 with Temporal at its max) | yes; no at Temporal's max |
| 3 | 223 | no |

- **Verdict:** no PgBouncer yet. Set explicit pools (around 5), size `max_connections` from a budget, and set the Temporal worker's concurrency.
- If a pooler is ever added: `RetentionPurge`'s session advisory lock breaks under transaction pooling. It also pins two connections per purge (up to 6 of 10).

**Provisioning**
- The roles/DB init script runs only on an empty volume and isn't idempotent.
- Flyway jobs mount SQL from the source tree (no migrator image).
- Connectors are registered only by `connector-init`, with no status check, plaintext, and hard-coded hosts.
- `notification_debezium` exists, though notification has no outbox.

**Migrations assume an empty DB.**
- wallet V3/V5 have no backfill (V5: a pre-V5 Wallet has no DISPUTED account, so `GET /wallets/me` gives 500).
- That's fine if the first deploy runs V1..Vn on an empty database. The habit must stop after it.

**Debezium recovery**
- The README's "a lost slot is repaired by the snapshot" is doubtful. With `snapshot.mode` default `initial` and offsets intact, it won't resnapshot. Run the drill and write the runbook.
- `max_slot_wal_keep_size` 4 GB is *per slot*, so 12 GB in the worst case.

**Kafka**
- Retention 7 d is the broker default, not pinned (the inbox 14 d > topic 7 d invariant depends on it).
- RF 1; no auth or TLS.

**Temporal**
- No mTLS or authorizer.
- The "temporal-schema fails on rerun" cause is unknown (the upstream scripts look idempotent). Capture `logs temporal-schema` next time. Also, `compose start` re-runs every one-shot.

**Dockerfile**
- Floating base tag.
- `USER flowpay` should be the numeric `USER 10001` (k8s `runAsNonRoot`).
- No `-XX:+ExitOnOutOfMemoryError`, no healthcheck.

**CI**
- Good: pinned SHAs, read-only token, no secrets used.
- Missing: image build/scan/publish, and Dependabot for Gradle, Docker and compose image tags.

**Observability**
- Logs go to both stdout (ECS JSON) and OTLP, so every line is duplicated.
- The lgtm stack is dev-only.

**Deferred and fine to state:** backups, HA, restart policies.

## Tier 5: performance (cheap fixes)

**R22 ✔ `FundingRepository.pendingTotal` scans every Funding of the wallet under the whole-wallet lock**, once per incoming Transfer. The only index is `(wallet_id, created_at, id)`.
- Fix: a partial index `WHERE status='PENDING'` INCLUDE amount.
- Use an inlined literal (`DSL.inline`), because a partial index won't match a bound parameter.

**R23 ○ Other performance items:**
- **Reconciliation page timing:** one page is up to 400 s of Stripe calls against a 300 s attempt, with no heartbeat.
- **Unbounded reconciliation result:** `ReconcileDay.finish` returns every mismatch string (Temporal blob limit).
- **Missing index:** `payment_event(payment_intent_id)`.
- **No retention:** `payment_event` grows forever.

## Tier 6: structure and standards (good material for the walkthrough)

**Layering and ADR-0005**
- `OpenFunding` inlines its rule ladder. It should be a `FundingChecks`, like `TransferChecks`.
- `OpenFunding` calls the repo directly while `SendTransfer` goes through ports: two doors to the same sums.
- `transfer/persistence/TransferParties` joins the `wallet` table, with no ArchUnit rule against it.
- payment's `dispute` package uses `topup.persistence` directly; reconciliation uses ports. `ownTableOnly` misses `top_up_trace`.

**ArchitectureRules**
- `allowEmptyShould` passes vacuously on a renamed package.
- There are no layer-direction rules and no tests.
- **No determinism rule for `..workflow..`** (bans `Instant.now`, `UUID.randomUUID`, `Clock`).

**Duplication that belongs in libs/platform**
- The listener plumbing appears six times, each with a hand-written constructor.
- Four identical 503 mappers, two identical webhook controllers and security chains.
- `RefundAttention` ≈ `MoneyStepAttention`; `Backoff` ≈ `StatusPolling`.
- The `ce_time` guard appears twice; the CloudEvents header strings are hand-copied; topic names are literals in 8 places.

**God classes**
- `PlatformAutoConfiguration` does 7 jobs.
- `EventDispatcher` mixes 5 concerns.
- `TopUpWorkflowImpl.run` is 55 lines with 4 exits, and `failWithoutRefund` falls through if it ever stops throwing.

**Your memory standards**
- **Switching on a call instead of a named local:** `StartTopUp:88`, `ManualSettlementController:36`, `RefundRetryController:36`, `StripePaymentGateway:183/204`, `StripeStatement:155`, `Authorizer:59`.
- **Inline switch/nested calls:** `RefundAttention:70-91` (a dense switch with side effects), the wallet adapters.
- **Hand-written constructors:** `EventDispatcher`, `Backoff`, `KycEventListener`, the reporting listeners.
- **Unnamed bindings:** unused catch variables should be `_`.
- **Controllers doing more than endpoints:** `MarkNotificationReadController` has an `@ExceptionHandler`; `KycApplicationController` parses input and builds a 422; the payment ops controllers build 409s inline.

**Contracts**
- `Problems` uses `HttpStatus.name()` for generic codes, which contradicts ADR-0012's `HTTP_<status>`, and Spring renames break the contract.
- Contract records have no validation, so `KycVerified{}` gives an NPE, retries, then the DLT.
- `OutboxEvent.aggregateType` picks the topic but isn't validated, so a typo stalls Debezium.

**Missing pieces**
- notification has no `ConstraintRegistry` and no registry test (ADR-0007).
- The `Clock` bean lives in a feature package (wallet, payment, kyc, reporting).
- `WalletProblems` reuses a Temporal contract constant as an HTTP code.

## Tier 7: doc drift (one sweep)

**wallet**
- CONTEXT.md still has Pots, Goals and the Handle change.
- The Ledger Account definition omits the Disputed account.
- schema.md's funding statuses are stale.
- ADR-0001 still has the dev trigger.
- The `ActivityPosition` javadoc says every id is UUIDv7, but Funding ids come from payment-service.

**payment**
- schema.md has no V10 section (outbox, heartbeat, grants, constraints).
- V1's comment says "no outbox" (V1 itself can't be edited, so fix it in schema.md).
- CONTEXT.md doesn't say that a dispute first seen WON publishes no Opened.

**ADRs**
- ADR-0013 lists 2 wallet operations, but there are 5. Its "only Declined triggers compensation" is also wrong.
- ADR-0014:21 and reporting CONTEXT.md:12 say "reset offsets" only. schema.md:59-66 has the right procedure (delete the inbox rows first).
- ADR-0009's role list lacks `admin`.
- ADR-0004 says `compareTo`, but `Money` uses `equals` (it's safe either way).

**Other docs**
- The README's dev funding line is stale.
- infra/README says "temporal-schema safe to re-run" and "snapshot repairs a lost slot". Both are unverified.
- notification schema.md still says "M1"; CONTEXT.md uses "Inbox" for two different things.

## Tier 8: test gaps

**Top-up workflow**
- No non-retryable failure from `fundWallet` or `openFunding` (R1/R2).
- **Replay histories exist only for top-ups (3).** None for disputes (weeks-long) or reconciliation. No held-refund Update and no attention loops in the recorded histories.

**payment web**
- Not exercised: `deserializeUnsafe` (a real account API version), NotConfigured → 500, Unavailable → 503, a non-ASCII payload, a valid signature with an unparseable event, and the same-key POST race.

**wallet**
- A dispute hold against a concurrent transfer or funding.
- A lock timeout on the funding row.
- Two disputes on one Funding.
- `GetMyWallet` figures under concurrent movement.

**Other services**
- reporting: the IST-midnight clock, the REPEATABLE READ claim, a concurrent dispute upsert.
- kyc: the PAN-verified race, end to end.

**Libs**
- No unit tests for `EventDispatcher`/`Inbox`/`Outbox`/`DatabaseFailureAnswers` on a connection failure.
- libs/contracts and libs/architecture have no tests at all.
- `Money` accepts `1E+999999999` (inputs are regex-guarded today).

---

## Decisions for you (D items, plus three implied)
1. **R8** client_secret: fetch from Stripe on demand, encrypting codec, or amend the docs.
2. **R4** a dispute on REFUND_FAILED: settled or wait?
3. **R11** reporting policy: add the second guard + audit, or amend ADR-0010 (and fix I-35.2).
4. **R12** the Transfer note in events.
5. **R16 / #71** the consumer outage policy (yours to lead).
6. **R21** a manual-settlement audit trail.
7. **R6** expiry/alert for PENDING Fundings.
8. **The first-deploy migration rule:** "V1..Vn on empty", and backfills from then on.
9. **Ledger reconciliation (R17):** build it now, or drop the table and say "deferred".

## Suggested fix order
1. **R1–R3** (workflow forward-path failure handler + attempt alerts). One design talk, then build.
2. **The alerting baseline:** the ALERT marker on breaches, Grafana rules for the ALERT marker, DLT depth, slot lag, the dead man's switch, PENDING age.
3. **Decisions 1–4**, then their small fixes.
4. **Cheap correctness and ops fixes:** R5, R7, R18, R19 (incl. the e2e migrate-notification line), R22, notification `ConstraintRegistry`.
5. **#71 design.**
6. **The deploy-readiness bundle (Tier 4) with the gateway milestone.**
7. **Structure, docs and tests (Tiers 6–8):** fold into the manual walkthrough, fixing as we go.
