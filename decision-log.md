# FlowPay decision log

Every decision in FlowPay, with the reason behind it, the alternatives turned down, and what it costs. It is written for interview prep: skim the bold lines, and read the details before an interview.

The log has two parts, because interviews ask about them separately:

- **Part S: System design.** Whiteboard-level choices: services and their boundaries, how they communicate, consistency, failure handling, data ownership, the security model. "Design a wallet onboarding flow" questions.
- **Part I: Implementation.** How it's built inside a service: code structure, libraries, persistence technique, algorithms, numbers, tests. "Walk me through your code" questions.

Many topics have one of each: the *what* (S) and the *how* (I). They link to each other.

**How to read an entry**

- **Decision.** What we chose.
- **Why.** The reason.
- **Rejected.** Alternatives considered and why they lost.
- **Cost.** What we accepted in exchange.
- **Who.** `you` = you decided; `agreed` = you proposed and Claude refined, or the reverse, and you accepted; `Claude` = Claude decided on its own (you delegated it or didn't answer). Know the `Claude` ones well: you didn't pick them, but you have to defend them.
- **Src.** Where it's written down: an ADR, issue, PR, doc, or `code` if it's only in the code.

**Keeping it current:** every new decision goes in here in the same change that makes it. Superseded entries are struck through, not deleted, so you can explain why a decision changed.

---

## 0. Where the code didn't match a written decision

Interviewers love "what would you do differently?" or "what did you get wrong?". This table is the honest answer, with what was done about each.

| # | Written decision | What the code did | Status |
|---|---|---|---|
| 0.1 | Public event payloads live in `libs/contracts` (issue #7, ADR-0011) | `KycVerified` and `KycRejected` were inside kyc-service | **Fixed** (uncommitted, `m1/verify-kyc`): moved to `contracts.kyc`. notification-service still has interim copies on its own branch: see 0.9. |
| 0.2 | #9 note: "#10's Verified-PAN uniqueness … will use ADR-0007's catch path, with a savepoint" | #10 chose check-first, with the index as backstop (I-5.4) | **Fixed**: `m1-features.md`, `schema.md`, `KycConstraints`, and a correction posted on #9 (2026-11-09). |
| 0.3 | ADR-0007: never log the database's message (it can hold row values) | On the Kafka consumer path, a database error went to Spring Kafka unchanged. Spring Kafka logs it and copies its message and stack trace into the DLT record. | **Fixed** (I-4.4): failures are sanitised before they leave the dispatcher. Tests prove a fake PAN in a DB error never reaches the DLT. |
| 0.4 | ADR-0002: "inbox written in the same transaction as their side effect" | #10 makes the registry call before that transaction (S-4.6) | **Fixed**: ADR-0002 amended. |
| 0.5 | `m1-features.md` listed an "oldest Submitted application" metric | Not built | **Fixed**: moved to Deferred (#10 Q14). |
| 0.6 | Issue #10 says `KycVerified` carries `displayName`, `phone` | `{customerId, verifiedAt}` (S-5.1) | **Fixed**: the #10 decisions were posted on the issue, amending this criterion (2026-11-09). Issue #11 was already amended in a comment. |
| 0.7 | Infra roles: `<svc>_migrator` "used only by Flyway" | Services ran Flyway at startup with migrator credentials, so the running app held schema-owner credentials | **Fixed** (S-3.7, 2026-11-09): the services have no Flyway; migrations run in a deploy step. |
| 0.8 | V1 migrations: "a nightly job deletes [inbox] rows" | Purge runs every 5h (PR #26) | **Fixed in docs** (`schema.md` ×3). The SQL comment stays, because editing an applied migration changes its Flyway checksum (I-3.6). |
| 0.9 | notification `V1`: id "set by the app"; consumer DTOs are "interim until `libs/contracts`" | notification-inbox (PR #27, separate branch) uses the DB default and local DTOs | **Fixed on `m1/walking-skeleton`** (2026-11-09): PR #27's two commits were cherry-picked on top of `m1/provision-wallet`. The ids are now set by the app (I-7.7), the type names come from `libs/contracts` (I-7.6), `ce_time` is merged with #10's dispatcher, and the tests use ADR-0012 codes. PR #27's own branch is unchanged. |
| 0.10 | #10 Q9: an unrecognised registry answer → `NonRetryableEventException` | No code path; the simulator can't produce one | Fine until a real HTTP adapter exists. Its mapper must do this. |
| 0.11 | `application.yml` cited "(D1)", a handoff-only reference | — | **Fixed**: now cites #9. |
| 0.12 | Issue #34: "A duplicate while the first request is still in flight → 409" | #33 chose blocking: the duplicate waits on the uncommitted key row, then replays the stored response (S-11.10) | **Fixed**: #34's text amended (2026-11-10). |
| 0.13 | `wallet-service/docs/schema.md` (M1): the ledger hangs off `wallet` via `wallet.ledger_account_id` | #33 chose `ledger_account.wallet_id` (S-10.3, S-11.2) | **Fixed**: schema.md updated on `m2/schema`. |
| 0.14 | ADR-0012: "The platform owns the generic codes: `UNAUTHENTICATED`, `ACCESS_DENIED`, `NOT_FOUND`, `VALIDATION_FAILED` and `INTERNAL_ERROR`" | #34 added four more platform codes, unprefixed: `IDEMPOTENCY_KEY_MISSING`, `IDEMPOTENCY_KEY_INVALID`, `IDEMPOTENCY_KEY_REUSED` (I-12.1) and `TEMPORARILY_UNAVAILABLE` (I-12.7) | **Resolved** (user, 2026-11-11): ADR-0012 amended on `m2/idempotency` to list all four. They are platform codes, as the ADR intends, and the list is the contract. |
| 0.15 | ADR-0006: the Ledger is "a domain service with a single entry point that posts a Journal Entry. It locks the affected Ledger Accounts … checks balance and limit invariants under those locks, and writes the Postings" | #35 split it into `lock` then `post`, with the business checks (limits, insufficient Main Balance) in the calling feature, under the ledger's locks (I-13.1). Posting is still the single entry point | **Resolved 2026-11-12** (you: "amend the ADR's wording according to the newer decisions"): ADR-0006 now describes lock then post, who checks what, the rejected single-call option, and the ArchUnit guard. |
| 0.16 | ADR-0012: "Services add domain codes, prefixed by their context (`KYC_COOLDOWN`)" | S-11.7's decline codes double as problem codes, and some carry no context prefix: `BALANCE_CAP_EXCEEDED`, `INSUFFICIENT_MAIN_BALANCE`, `TRANSFER_MAXIMUM_EXCEEDED`, `OUTFLOW_LIMIT_EXCEEDED`, `INFLOW_LIMIT_EXCEEDED` (`WALLET_NOT_OPEN` happens to have one). #35 returns `WALLET_NOT_OPEN` as a code; #36/#37 will return the rest | **Resolved 2026-11-12** (you: "prefix them with their context"): all take `WALLET_` (I-13.13), in the schema, enums, events and API alike. |
| 0.17 | ADR-0010: 403 is for "status gates on the caller's own resources (frozen Wallet, KYC not verified)", a policy | S-11.7 made a non-OPEN sender a Declined Transfer (`WALLET_SENDER_NOT_OPEN`, a committed row, 422), and #35's Funding does the same with `WALLET_NOT_OPEN`. POST /v1/transfers has no `Action`. Found by the #36 review | **Fixed** (S-12.12, 2026-11-12): you chose the recorded decline; ADR-0010 amended on `m2/transfer`. |
| 0.18 | S-12.7's reason for not resolving a retired Handle: "people change a Handle to get away from someone" | S-11.14 shows the counterparty's **current** Handle in Activity, and S-12.4 in `GET /v1/transfers/{id}`. After Ravi changes his Handle, Asha reads his new one off an old Transfer and can send to it. Latent: nothing changes a Handle yet. Found by the #36 review | **Fixed** (S-12.13, 2026-11-12): each Transfer stores both Handles as they were; S-11.14's "current Handle" part is superseded for Transfers. |
| 0.19 | One fact, one answer: a caller without a Wallet | `POST /v1/dev/fundings` answers 404 `NOT_FOUND` (`WalletNotFoundException`), `POST /v1/transfers` 409 `WALLET_NOT_PROVISIONED` (`WalletNotProvisionedException`), `GET /v1/wallets/me` 404. Found by the M2 structure review (I-14.9) | **Fixed** (2026-11-12, you: "409 WALLET_NOT_PROVISIONED"): both POSTs throw one `WalletNotProvisionedException` (`wallet.usecase`) answered by `WalletProblems.notProvisioned()`. `GET /v1/wallets/me` keeps 404: there the resource itself is missing, and #11's app polls on it. |
| 0.20 | #37 acceptance: "A test gives a Wallet a second Customer Ledger Account and the Balance Cap counts both" (and S-10.3: "testable in M2") | V3 allows only `MAIN_BALANCE` (one per Wallet, `uq_ledger_account_main_balance`) and `FUNDING_CLEARING` as kinds, so no second Customer account can exist in the database. #37 covers the sum in the domain (`LockedLedgerAccountsTest`) and the locking in code (all of the gaining Wallet's accounts go to the one lock, I-15.5). Since the review (I-15.8) the rule is also enforced at runtime: `heldBy` refuses a Wallet not locked through `Ledger.lockWithWholeWallet`, so a Balance Cap check over a partial lock fails every test that reaches it | **Deferred to M3** (you, 2026-11-13: option b): the database test of a second Customer Ledger Account lands with Pots, when the `POT` kind exists for a real reason. No schema change now. Until then #37's criterion is met in the domain and by the runtime guard only. Pots were shelved (S-10.1); the test now lands with #54's `DISPUTED` kind (S-22.9). **Closed 2026-11-23** on `m3/disputes`: provisioning opens the Disputed account; `LedgerTest.whatAWalletHoldsCountsItsDisputedAccount` (database: the whole-Wallet lock takes both accounts, `heldBy` and `held` sum them) and `SendTransferLimitsTest.theRecipientsDisputedMoneyCountsTowardsTheirBalanceCap` (end to end: money moved into Disputed still fills the cap). Both fail when either sum is narrowed to `MAIN_BALANCE` (checked by mutation, then reverted). Money gets into Disputed through a test helper until the dispute hold exists. |
| 0.21 | ADR-0005: read-only views may bypass the domain; writes go through each feature's own repository | `limit.persistence.WindowTotalsRepository` reads the `transfer` table (its `status` and `created_at`) from outside the Transfer feature, and its result is an input to a Limit decision, not only a view. A new Transfer status would need a matching edit there that the compiler won't flag. Found by the design reviewer (I-15.8) | **Fixed** (you, 2026-11-13: "only as much access as it logically requires, through methods"; option b). Limit owns the `WindowTotals` port, Transfer implements it (I-15.9, b7950b3 on `m2/limits`). Whether #38 Activity follows the same rule is the first question of its design session. |
| 0.22 | ADR-0006: "the Ledger knows no Wallet, Funding or Transfer" | Since S-10.3 / S-11.2 a Ledger Account carries `wallet_id`, and #37 adds ledger methods keyed on it (`lockWithWholeWallet`, `held`, `heldBy`). The ledger never loads or uses a Wallet, and the ArchUnit rule (no package dependency) passes; only the ADR's sentence is broader than the code. Found by the design reviewer (I-15.8) | **Fixed** (you, 2026-11-13: "make the sentence precise"): ADR-0006 now says the Ledger knows no Funding or Transfer, and a Wallet only by id: a Ledger Account records its owner's id, so the Ledger can lock or sum one Wallet's accounts, but never loads or interprets a Wallet (b7950b3 on `m2/limits`). |
| 0.23 | ADR-0010: "Every such rule lives in one place, the `authz` package", naming "a Transfer being Completed, which decides whether its recipient may see it" | Activity's received list applies that rule as a SQL filter (`ReceivedTransfersActivity`, `status = 'COMPLETED'`, on the partial index), not through the `VIEW_TRANSFER` policy. Same answer, second place. Found by the #38 design reviewer (I-16.2) | **Fixed** (you, 2026-11-13: the variant, "like a WHERE under RLS: always go through the policy, layered with our own WHERE"): the query keeps its filter (full pages, partial index) and the policy is asked about every listed Transfer, sent and received, with the last word; a Deny fails the page (I-16.3, 04b346f on `m2/activity`). ADR-0010 now has a bullet for lists. |
| 0.24 | S-14.3: keyset paging shows every item once while scrolling | A movement committed after a page was read, but dated earlier than that page's last item, is skipped until the client starts again from the top. Two ways it happens: (a) a Transfer Maximum decline is dated before any lock (accepted in I-15.8), so it can commit after a later locked Transfer of the same sender; (b) instances with skewed clocks date serialized commits out of order. Found by the #38 correctness reviewer (I-16.2) | **Accepted, documented** (you, 2026-11-13: (a)): the skip is bounded to one scroll session and the movement is never lost; the Activity API says a cursor never shows what committed after its page was read and pull-to-refresh starts without one (I-16.3, 04b346f). Monotonic per-Wallet dates rejected for now: a query under every money lock and dates that stop being wall time, for a window of milliseconds. Revisit if a client ever pages from a cursor kept for long. |
| 0.25 | S-17.1 and #49: the `temporal` and `temporal_visibility` databases are "created by Temporal's schema tool in a one-shot job" | `infra/postgres/init` creates the `temporal` role and both databases (owned by it), as it does for every service. The `temporal-schema` job then runs `temporal-sql-tool setup-schema` / `update-schema`, which create the tables only | **Claude, 2026-11-19**: letting the tool create the databases would need `CREATEDB` on the `temporal` role, and every other database is created by the init script. The schema tool still owns everything inside them. **Accepted** (you, 2026-11-23: "it's working fine like that"). |
| 0.26 | Issue #50: "decline code `WALLET_FUNDING_LIMIT_EXCEEDED`" | V4 adds two codes: `WALLET_FUNDING_MAXIMUM_EXCEEDED` for a single top-up over the Funding Maximum, and `WALLET_FUNDING_LIMIT_EXCEEDED` for the window (I-20.2) | **Claude, 2026-11-20**: mirrors Transfer's split. **Accepted** (you, 2026-11-20: "keep both"). |
| 0.27 | S-18.2: Open Funding's order is "idempotency check → Wallet status → window sum → insert", with the lock before the status check | The idempotency check runs after the Wallet lock too (I-20.6) | **Claude, 2026-11-20**: an overlapping retry would otherwise hit `pk_funding`. Same rule as S-18.4: every deciding read after the lock wait. **Accepted** (you, 2026-11-23: lock the resource that is sure to exist, the Wallet's Ledger Accounts, then do the rest; two runs can't both get past that lock). Locking the Funding row itself was considered and rejected: on a first run the row doesn't exist, and Postgres's `FOR UPDATE` locks nothing for a missing row (no gap locks), so two runs wouldn't wait for each other. Open Funding runs at READ COMMITTED (the default), so the waiting run's lookup sees the committed row. |
| 0.28 | S-18.4: FundWallet answers a Cancelled Funding as declined | The use case returns a third result, `FundWallet.Cancelled` (I-20.11); the activity adapter throws a non-retryable `FundingCancelled` failure instead of answering DECLINED (S-18.4 amended, I-20.17) | **Claude, 2026-11-20**: a Cancelled Funding has no decline reason, so `Declined` would carry an invalid shape. The contract mapping S-18.4 describes still happens, one layer up. The contract itself (non-retryable `FundingCancelled`) was already your call, I-20.17. **Accepted** (you, 2026-11-23: the use case reports `Cancelled`, the adapter turns it into the failure). |
| 0.29 | Issue #51: "currency from the Wallet" | payment-service can't read a Wallet, so the currency is a constant, `TopUp.CURRENCY = INR` (every Wallet is INR, S-16.16); the request has no currency field. A Wallet in another currency would get a non-retryable `INVALID_FUNDING_REQUEST` from Open Funding (I-21.2) | **Fixed** (you, 2026-11-20: "a single source of truth, not magic strings"; option A): the client names the currency, as for a Transfer, and wallet-service, the only record of the Wallet's currency, checks it. `TopUp.CURRENCY` removed; the minimum is `TopUp.minimumFor(Currency)`, an exhaustive switch; V2's CHECK no longer copies the ₹100; the refusal wording switch is gone (I-21.12). |
| 0.30 | 0.19: one fact, one answer: "no Wallet" is 409 `WALLET_NOT_PROVISIONED` | A top-up by a Customer with no Wallet is Refused like any Open Funding decline, so `POST /v1/top-ups` answers 422 `WALLET_NOT_PROVISIONED`, not 409 (S-19.6, I-21.5) | **Fixed** (you, 2026-11-20, on Claude's recommendation): 409. Still recorded as REFUSED with `topUpId` in the body; only the status follows 0.19. The code is one constant, `OpenFundingResult.WALLET_NOT_PROVISIONED` in the shared contract, used by both services (I-21.12). |
| 0.31 | ADR-0012: services' domain codes are "prefixed by their context"; the platform's own codes are listed | The `ops` gate's deny reason, which is also the 403 problem's `code`, is `OPS_ONLY`: no prefix, and not in ADR-0012's platform list (I-23.7) | **Fixed** (you, 2026-11-21): renamed `PAYMENT_OPS_ONLY`, prefixed by the context whose action it gates, like every service code. ADR-0012 unchanged. A future `ops` action elsewhere gets its own context's code. |
| 0.32 | S-20.7, I-22.3: `CancelFunding` answering COMPLETED or DECLINED "can't happen here: alert, no automatic action" | Since the `Saga` refactor, the release also runs after a declined FundWallet, where DECLINED is the expected answer; it counts as released and doesn't alert. COMPLETED still alerts (S-21.13) | **Accepted** (Claude, 2026-11-21, following your call to use `Saga`): a compensation must be idempotent, and DECLINED means the reservation is already gone. Before a payment, DECLINED is still impossible by construction (only FundWallet declines a Funding), so the only alert lost is for a case nothing can produce. |
| 0.33 | S-21.13, I-23.10: `Saga` "stop at the first compensation that throws … a throw is a broken invariant and fails the workflow"; "an `ActivityFailure` still fails the workflow" | No compensation fails the workflow any more: the refund catches `ActivityFailure` and holds REFUND_NEEDS_ATTENTION, and the release calls Cancel Funding again until it is answered (S-21.14, I-23.11, I-23.12) | **Accepted** (you, 2026-11-21: "option 3 for the refund, option 2 for the release", then "make the release retry the call itself with alerts"). The saga's options are unchanged; only what a compensation throws changed. S-21.13 is marked superseded for the throw. |
| 0.34 | S-25.7: "the service refuses to start with that location outside `local`/`e2e`" | Services never run migrations (S-3.7): compose's `migrate-wallet` job does. The guard moved to where the numbers land: `db/local/afterMigrate.sql` writes `limit_tier`'s table comment `flowpay:local-limits`, and wallet-service's `LocalLimitsGuard` refuses to start on a marked database outside `local`/`e2e` (I-27.4) | **Accepted** (you, 2026-11-25; proposed by Claude): same protection, different trigger. |
| 0.35 | S-25.4: WireMock stubs "recorded from real test mode" | No Stripe keys were available to record with: the three stubs (create, retrieve, cancel) are hand-written in the shapes Stripe's API reference documents (I-27.8) | **Accepted** (you, 2026-11-25; proposed by Claude): record them once you have run Bruno against test mode, or accept hand-written stubs checked by Bruno. |
| 0.36 | S-25.5: property `flowpay.payment.top-up.payment-window`; "about 15 s in the `local`/`e2e` profiles" | Named `flowpay.top-ups.payment-window`, under the existing `flowpay.top-ups` prefix; `local` is 1 minute (a human must click through Stripe's 3-D Secure test page in time), `e2e` is 15 s (I-27.2) | **Accepted** (you, 2026-11-25; proposed by Claude). |
| 0.37 | Issue #51: PaymentIntent with "3-D Secure required"; its AC "a Stripe adapter test asserts … 3-D Secure" | `request_three_d_secure=automatic`, not `any` (S-26.1); the adapter test asserts `automatic` (I-28.1). Issue text not edited (the issue is the history) | **Accepted** (you, 2026-11-25: "just make it automatic"). |
| 0.38 | S-29.8 and issue #65: dispute events "keyed by dispute id" | The outbox's key (`aggregate_id`, `OutboxEvent.aggregateId`) is a `uuid`, and Stripe's `dp_…` isn't one; keyed by the disputed Top-up instead | **Fixed**: S-29.8 amended (2026-11-26); issue #65's body updated. |
| 0.39 | S-29.6: "the primary key is the dedup, so no separate inbox table" | `libs/platform`'s `EventDispatcher`, which reporting needs for skipping, the DLT and validation, records every event in the `inbox` table | **Fixed** (you, 2026-11-26): S-29.6 amended; reporting keeps the inbox, the PKs stay as a second guard. Issue #67's body updated. |
| 0.40 | Issue #66 AC: "`docker compose up` starts reporting-service with its migrations applied" | `infra/compose.yaml` runs no service, only infrastructure and the `migrate-*` jobs; services run with `bootRun` (local) or in `e2e/compose.e2e.yaml`. `up` applies reporting's migrations (`migrate-reporting`) and the service starts with `bootRun`; its e2e container comes with #70 | **Accepted** (Claude, 2026-11-26): same as every other service. Issue text not edited. |
| 0.41 | S-38.34: "an admin endpoint cancels" a stale Funding | ADR-0010 keeps `admin` read-only; money-state actions are `ops`'s | **Fixed** (you, 2026-12-07): `ops` endpoint; S-38.34 corrected in place. |
| 0.42 | S-30.4 puts R4 (a dispute on a REFUND_FAILED Top-up) in this fix, but the review listed it as your choice, "settled or wait?", and S-30's "Open" line still names it | Built as settled: the code already had the REFUND_FAILED alert, which waiting made unreachable, and waiting risked paying the Customer twice | **Accepted** (Claude, 2026-12-24): stays as built. Disputes are frozen as a side feature (you, 2026-12-24). |
| 0.43 | S-40.7: a timeout per service at the gateway | One timeout for every service, 15 s (I-43.3) | **Accepted** (Claude, 2026-12-24): the gateway library has one client for all routes, a waiting request costs almost nothing on a virtual thread, and the breakers stay per service. Revisit if one service must fail faster. |

---

# Part S: System design

## S-1. Services and boundaries

**S-1.1 Three bounded contexts, one service each: kyc, wallet, notification.** Identity belongs to Keycloak and is not a FlowPay context.
- Why: each context owns its language and data. Keycloak already does identity well.
- Src: `CONTEXT-MAP.md`.

**S-1.2 Contexts talk only through events. No synchronous calls between services.**
- Why: a service keeps working when another is down, and delivery through the outbox is crash-safe.
- Cost: eventual consistency. The Customer polls `GET /current`, and the Wallet appears a moment after verification.
- Src: `CONTEXT-MAP.md:21`.

**S-1.3 Contexts share event contracts only, never domain types or tables.** Public contracts live in `libs/contracts`.
- Why: a shared domain class couples deploys. A contract is a deliberate, versioned API.
- Src: `CONTEXT-MAP.md:24`, #1, #7.

**S-1.4 Wallets, Pots, Transfers and the ledger live in one service.**
- Why: every money movement between FlowPay's own accounts must be atomic. One DB transaction does that; two services would need a saga with compensations.
- Rejected: a separate ledger or transaction service. It brings saga complexity and tight coupling for "no independent scaling or ownership benefit".
- Cost: a bigger service. Sagas appear only at the external boundary (the future payment-service for top-up and payout).
- Src: ADR-0001.

**S-1.5 Wallet is created by reacting to `KycVerified`.** There is no "create wallet" API, and Wallet never calls KYC.
- Why: creating a Wallet involves no Customer decision. The KYC gate is enforced by the event, not by a request-time call.
- Cost: provisioning must be idempotent. Once KYC can be revoked, Wallet will need its own local view of KYC status, fed by events.
- Src: ADR-0003.

**S-1.6 The Identity Registry is an external system behind a port.** M1 uses a simulator.
- Why: it's the one dependency with a real second implementation coming (ADR-0005).
- Trust assumption: the registry is trusted. A stolen PAN, name and DOB would pass; Review Required is the escalation path.
- Src: `m1-features.md`.

**Likely questions**
- *"Why not a microservice per entity, or a separate ledger service?"* → S-1.4: atomic money movement without sagas. Split on business capability, not nouns.
- *"What if wallet-service is down when KYC verifies?"* → The event waits in Kafka. The outbox guaranteed it was published, and wallet-service catches up when it's back.

## S-2. Consistency and messaging

**S-2.1 Transactional outbox, relayed by Debezium CDC to Kafka.** A service writes its event to its own `outbox` table in the same transaction as the state change.
- Why: publishing after commit is a dual write. A crash in between loses the event, and publishing before commit can announce a change that rolls back.
- Rejected: direct publish; an in-app polling relay (CDC has lower latency and adds no polling load).
- Cost: Kafka Connect is more infrastructure. **Risk:** a stopped connector's replication slot makes Postgres keep WAL until the disk fills. Mitigated by `max_slot_wal_keep_size=4GB` (the slot is invalidated instead) and a slot-lag metric on a Grafana dashboard.
- Src: ADR-0002, #7, PR #25.

**S-2.2 At-least-once delivery plus idempotent consumers.** Each consumer has an `inbox` table written in the same transaction as its side effect, keyed by `(consumer_group, event_id)`.
- Why: exactly-once delivery doesn't exist across a database and Kafka. Dedup at the consumer does the job.
- Limit: the inbox doesn't stop duplicate *external* calls. Those need a state guard (S-4.6).
- Src: ADR-0002, #8.

**S-2.3 One topic per aggregate type, `flowpay.<context>.<aggregate>`, keyed by aggregate id.**
- Why: the key gives per-aggregate ordering (a `KycVerified` never overtakes its `KycApplicationSubmitted`).
- Events are CloudEvents in binary mode: metadata goes in headers, so a consumer can route on type without parsing the body. Payloads are JSON.
- Topics are created explicitly (auto-create is off). 3 partitions; RF 1 locally, RF 3 with `min.insync.replicas=2` intended in production.
- Cost: JSON has no schema enforcement. Avro or Protobuf with a schema registry is a planned upgrade.
- Src: #7, ADR-0002.

**S-2.4 Internal and public events share the aggregate's topic. Consumers skip event types they don't handle.**
- Internal = its contract isn't published in `libs/contracts`.
- Only an unknown *version* of a handled type is an error.
- Rejected: a separate internal topic. It "buys little": consumers must skip unknown types anyway.
- Cost: nothing technically stops another context consuming an internal event, so **no event may carry anything sensitive** (this drove S-5.2).
- Src: ADR-0011.

**S-2.5 Failed events: retry in place (blocking), then a dead-letter topic.** Re-drive from the DLT by hand.
- Amended 2026-12-24 (you, telling the outbox/inbox story): **every dead letter alerts.** Someone (an engineer, later perhaps an AI agent) then investigates. Claude's addition: a human approves the re-drive, since it changes real data. Until now nothing told anyone, and the DLT forgets after 7 days. Built as I-4.7.
- Why blocking: it keeps per-key order.
- Rejected: non-blocking retry topics (`@RetryableTopic`), because they reorder events.
- Cost: head-of-line blocking. One failing record stalls its partition while it retries.
- Src: #8, PR #26.

**S-2.6 Retention: outbox 7 days, inbox 14 days.**
- Why 14 days for the inbox: topics and DLTs each keep records 7 days, so an event can come back about 14 days after it was processed (a replay, then a re-drive). The inbox must still remember it.
- Src: PR #25, #26.

**S-2.7 While a consumer's own database is down, its events wait; none is dead-lettered (#71, 2026-12-24).** After a failure the platform asks the database `SELECT 1`. No answer: wait and try again, without limit. An answer: the failure counts as one of the event's 5 attempts, then the DLT.
- Why waiting is fine: you: every event of the topic needs the same database, so all behind it would fail too. Head-of-line blocking hurts only when the events behind could succeed.
- Why not a time limit: you proposed "give up after a while, then the DLT", for an event that breaks its own connection every time and so looks like an outage. Claude's correction: a timer can't tell that from a long outage, and would dead-letter good events once it ran out. A healthy database is what tells them apart, so the give-up counts failures while the database answers.
- Alerts: you: as soon as it is noticed. Then every 24 h, as the others, and a log line when it is over.
- Rejected: sorting by SQLSTATE (`08`, `53`, `57P0x`) first. It was explained and planned, then dropped while building: the probe is needed anyway for the strange event, and answers the question alone.
- Cost: a database that answers but refuses writes (full disk, read-only replica) counts as healthy, so its events are dead-lettered. A database that keeps dropping and coming back can use up a good event's 5 attempts. An outage past the topics' 7 days loses events.
- Not covered: another system being down. The Identity Registry got its own answer on 2026-12-28, stepping out of the queue: S-37.8.
- Who: you (wait, alert at once), Claude (the probe). Built as I-4.8.

**Likely questions**
- *"Exactly-once?"* → No: at-least-once plus an idempotent consumer, with the inbox in the same transaction. External side effects need their own guard.
- *"Why Debezium and not polling?"* → S-2.1. Name the WAL risk and its mitigation yourself.
- *"Why not retry topics?"* → Ordering.

## S-3. Data ownership and storage

**S-3.1 Each service owns its own Postgres database.** No service reads another's tables; Debezium reads only its own service's `outbox`.
- Src: ADR-0002, #2.

**S-3.2 The schema is the source of truth, and the database enforces invariants.** Unique and partial unique indexes, CHECKs, triggers, and column-level grants make rules hold even if the code has a bug.
- Example: `kyc_app` may UPDATE only `status`, `rejection_reason` and `decided_at`, so everything else is immutable after insert.
- Src: ADR-0008, #6.

**S-3.3 KYC keeps the decision record apart from the evidence.**
- `kyc_application` holds status, reason, the PAN HMAC and times. `kyc_evidence` holds the encrypted PAN, name and DOB.
- Why: evidence can later be purged or crypto-shredded for retention law without losing the audit trail.
- Src: `m1-features.md`.

**S-3.4 Least-privilege database roles per service:** `migrator` owns the schema, `app` has DML only, `debezium` has replication plus `outbox` only.
- A running service holds only `app` credentials; `migrator` is used only by the migration step (S-3.7).
- Src: #2, PR #15.

**S-3.5 Money is decimal (`NUMERIC` / `BigDecimal`), never floating point, never rounded implicitly.** Amounts travel as strings. INR only for now.
- Rejected: integer minor units (the other common approach).
- Src: ADR-0004 (details in I-3.5).

**S-3.6 Ledger concurrency: pessimistic row locks in a fixed order (M2+).**
- Rejected: optimistic locking, because hot Wallets would cause retry storms. `SERIALIZABLE`, because it's harder to reason about.
- Cost: it deliberately breaks DDD's "one aggregate per transaction". A deadlock means the lock order was violated, which is a bug.
- Src: ADR-0006.

**S-3.7 Migrations run in a deploy step, never in the service; a running service holds only `<svc>_app` credentials (fixes 0.7).**
- What was there: each service ran Flyway at startup as `<svc>_migrator`. Nobody had decided this. It came in with the outbox commit `070fb8a` (2026-11-07) because Spring Boot runs Flyway on startup whenever it's on the classpath. The app's queries already used `<svc>_app`, but the schema owner's password sat in every running service's environment. Anyone who compromised a service could drop tables or disable the triggers and grants that protect the data (for example, the terminal-status trigger and the immutable `pan_hmac`).
- Decided: the services have no Flyway on their classpath and no `spring.flyway` config. Migrations run as `<svc>_migrator` in a step between "artifact built" and "new version starts":
  - Locally, compose's `migrate-*` jobs, which already existed.
  - In tests, `ServicePostgres` migrates each service's database once per test JVM.
  - In production (not built yet), a one-off deploy job, such as a Kubernetes Job or a pipeline step. Only that job holds the migrator password.
- Why: the service doesn't need schema-owner rights, so it shouldn't have them. Least privilege (S-3.4) now holds at runtime, not just for queries.
- Rejected:
  - Keeping startup migrations and accepting the risk: it is the risk S-3.4 exists to remove.
  - Running `flywayMigrate` as part of the Gradle build, locally and in CI (the user's first proposal): it removes the password from the runtime, but a build is not a deploy. A build doesn't know which database it targets, and the same artifact goes to every environment. CI builds every PR, including abandoned and untrusted ones, so it would hold the production migrator password and apply unmerged migrations to a real database. The schema would also change at build time, not in step with the deploy (a rolling deploy needs old and new code to work against one schema). The build already does the safe half of this: codegen applies the migrations to a throwaway database (I-3.2).
  - Short-lived migrator credentials fetched at startup: more machinery, and the service still runs DDL.
- Cost: every deploy needs a migration step before the new version starts. A service no longer brings its own schema up to date, so `bootRun` needs compose's `migrate-*` jobs to have run first (they run on `docker compose up`).
- Who: the user proposed not migrating in the service and moving it into the build; Claude argued for deploy time instead; the user agreed (2026-11-09).

## S-4. Failure handling

**S-4.1 A technical failure never becomes a business outcome.** A registry outage leaves the application Submitted; it's never Rejected.
- Src: #10, `m1-features.md`.

**S-4.2 Constraint violations fall into three categories, and the database's error text is never logged.**
- Expected: the constraint is the concurrency mechanism, so the result is a normal outcome.
- Validation gap: Java should have caught it, so return 422.
- Invariant breach: a bug, so return 500 and alert.
- Unregistered constraints count as Invariant breach, so a new constraint fails loudly.
- Why never log the text: Postgres messages include row values, which can be PII.
- Src: ADR-0007.

**S-4.3 Errors are RFC 9457 `problem+json` with a stable machine code.** Clients branch on the code, never on the HTTP status or the text. See I-6.3.
- Src: ADR-0012.

**S-4.4 Two retry layers around the external registry: fast in-process retries, then the queue's retries, then the DLT.**
- Why: in-process retries absorb blips. The queue's retries cover longer outages and end at the DLT, where nothing is lost.
- Cost: the layers multiply, so the totals must stay under Kafka's poll limit (numbers in I-5.6).
- Not done yet: a circuit breaker.
- Who: Claude (#10 Q10, delegated).

**S-4.5 Every consumer must tolerate replays.** Redeliveries, DLT re-drives and connector re-snapshots all happen. The inbox catches the same event; a state guard catches a different event with the same effect.

**S-4.6 Don't hold a database transaction across an external call.** Read, then call the external system outside any transaction, then write the result in one short transaction that re-checks the state.
- Why: a call that can take seconds (with retries) would hold a connection and locks the whole time.
- Rejected: a webhook flow, where the verifier publishes its own result event. Real KYC vendors do callbacks, but the issue scoped a synchronous port, and an external registry wouldn't publish onto our Kafka.
- Cost: the external call repeats on every redelivery, so it must be safe to repeat (a read). The state may change between the call and the write, so the write is guarded.
- Who: you ("holding the tx is bad"). Src: #10 Q8, ADR-0002 amendment. How: I-4.3.

**S-4.7 Failure drills on the real stack (2026-12-29).** You asked what happens when each part dies. On the e2e stack, each was killed with SIGKILL while money moved, then started again: gateway, wallet (mid-transfers, before a top-up, after its charge), payment (past the payment window, webhook never resent), Temporal, Kafka with Debezium, Postgres (mid-transfers), Keycloak.
- Result: no money lost or doubled. Ledger sum 0, every balance equal to its Postings, 632 Transfers, 14 funded Top-ups, exactly the 1,326 notifications expected.
- Why it holds: a Transfer is one transaction with its idempotency key; a Top-up's progress lives in Temporal and every step is idempotent; events wait in the outbox.
- Found: S-4.8, and three gaps for the deploy-readiness review: no restart policy on any long-running container; alerts are log lines nobody is sent; one Postgres with no backup, and Keycloak's users on no volume.
- Second round the same day ("doomsday", you asked for every combination), under live traffic with an independent tally of every balance. Postgres: out of connections, rows and a table locked, frozen, off the network, disk full, WAL full. Debezium and Kafka each dead and frozen alone; the replication slot lost; Kafka's volume wiped. 18 rounds of combined outages (every three of ten parts in every up/down mix), then all ten killed at once. 10 refunds and 20 disputes in flight through six crashes. Attacks: races, forged tokens and webhooks, junk input, reading others' data.
- Result: money exact in every drill (16,261 Transfers, 576 funded Top-ups, 0 mismatches), no notification missing or doubled at the end.
- Found (1 is fixed in S-4.9, the rest not yet): (1) a lost slot stops events silently: Debezium retries forever (`errors.max.retries` -1) and reports RUNNING, services report UP, nothing alerts. Dropping the slot alone doesn't repair it; dropping it and resetting the connector's offsets does, within the outbox's 7 days. With `snapshot.mode=when_needed` dropping the slot is enough, but it still doesn't heal by itself, so an alert is needed too. (2) Temporal, wallet and Kafka Connect exit if Postgres or Kafka isn't up when they start, and Postgres stays down after a full WAL disk: restart policies. (3) Postgres unreachable is a 500 after up to 30 s, not a quick 503. (4) Keycloak's dev database lost a just-created user on SIGKILL (most likely its delayed write; not traced further).
- Not drilled: slow or lossy networks, outages of days, losing Postgres's disk (no backup to restore), a machine power cut (only processes were killed), high load. The scripts were throwaway, not in the repo.

**S-4.8 wallet-service starts without Temporal and starts its worker once Temporal answers (branch `fix/wallet-starts-without-temporal`).** Found by S-4.7: Temporal's Spring starter starts the worker once, as the last step of startup, and a failure stopped the service. A wallet restart during a Temporal outage took Transfers down too.
- Why: only top-ups and disputes need Temporal in wallet; Transfers, balances and Activity don't. Calls made meanwhile wait in Temporal.
- payment-service keeps the old behaviour: without Temporal it does little but show old Top-ups.
- Rejected: only a container restart policy (the service would loop, with Transfers down, until Temporal is back).
- Cost: a wrong Temporal address or namespace no longer stops the service at startup; it alerts at once, then every 24 h.
- How: `spring.temporal.start-workers: false`, and `wallet/shared/temporal/WorkerStart` tries every 10 s. It is safe to try again: the SDK asks the server before it changes anything.
- The new test's context was wallet's 31st, which passed the test Postgres's 300 connections (31 pools of 10) and failed another test. The limit is 400 now: Spring keeps at most 32 contexts.
- Who: you (wallet yes, payment no); Claude (the how).

**S-4.9 A lost replication slot alerts, and one script repairs it (2026-12-29, branch `fix/wallet-starts-without-temporal`).** Found by S-4.7: after losing its slot Debezium retries forever and reports RUNNING, so no event leaves and nobody is told. Money is unaffected; notifications stop and new Customers get no Wallet.
- Each publishing service checks its own slot every minute (`ReplicationSlotAlerts`, platform) and alerts when more than 1 GB waits (a quarter of the 4 GB cap: the early warning) or the slot is lost, then every 24 h.
- Connectors use `snapshot.mode=when_needed`; `infra/debezium/repair-lost-slot.sh <service>` drops the dead slot and restarts the connector, which publishes the outbox again. The inbox skips what was already handled.
- Rejected: `when_needed` alone (drilled: it doesn't heal while the dead slot exists). A limit on Debezium's retries (`errors.max.retries`=5 showed no difference after 40 s, and Debezium must outlast long outages). Services dropping the slot themselves (needs replication rights; dropping a working slot loses events).
- Cost: a person must act within the outbox's 7 days. A slot that doesn't exist at all is not alerted, since that is normal before the connector's first start. The alert is still only a log line until alert delivery exists.
- Proof: drilled on the real stack with 1,857 Transfers; all three services alerted within about 30 s, every notification arrived once after the repair.
- Who: you (fix it now); Claude (the how). ADR-0002 amended.

**S-4.10 Kafka stays; Redpanda was tried and dropped (2026-12-29).** You wanted lighter infrastructure for a cheap server. Swapped on a branch; all tests, e2e tests and most failure drills passed, and money was right in every drill.
- Why not: consumers could stop reading without any error, while connected and reported Stable. It happened after long broker outages (45 s) with the client's default settings, and after the broker's data was wiped even with the workaround (`metadata.recovery.strategy=none`): fine three times, stuck the fourth. Only restarting the service brought it back. Likely cause (from another project's report, not proven here): the client reopens its session without the topic's id and drops Redpanda's answers silently.
- The saving is small: about 180 MB after the drills with safe settings, against 234 MB for kafka-native (not identical tests). The 103 MB measured first was in developer mode.
- Also learned: its image defaults to developer mode and answers producers before data is on disk; it refuses to start after 5 unclean stops unless `crash_loop_limit` is raised; it starts a 30-day enterprise trial.
- Not done: the same wipe test on Kafka, so this is no proof that Kafka passes it. In the 45 s freeze, Kafka recovered with its defaults and Redpanda didn't.
- Bigger savings for the server: monitoring off it (757 MB), service startup and memory settings (about 220), smaller Keycloak and Connect heaps (about 175). 8 GB still recommended; decided at deployment.
- Who: you (try it, then drop it); Claude recommended both.

**S-4.11 Three recovery faults found by those drills, fixed (2026-12-29, branch `fix/recover-after-outages`).** All three were there before Redpanda.
- **A service that started while Postgres was down stayed broken, and reported healthy, until restarted.** Boot asks the database for its kind once, at startup; without an answer jOOQ kept a generic dialect, and Postgres refused its writes. Fix: `spring.jooq.sql-dialect: postgres` in `flowpay-platform.yml`. Test: `DatabaseDownAtStartTest`.
- **Debezium took about 5 minutes to resume after a 45 s Kafka freeze.** Kafka Connect waits up to 5 minutes for a lost worker to return, and we run only one. Fix: `CONNECT_SCHEDULED_REBALANCE_MAX_DELAY_MS: 0`. On Kafka, events now flow within about 15 s. Cost: with several workers, a brief restart of one would move its connectors at once.
- **A recovered Top-up could ignore its payment.** After Temporal's Reset, Stripe's signal can arrive while the workflow still replays and doesn't know its PaymentIntent, so it was dropped as someone else's. The money was safe: the end of the payment window asks Stripe. Fix: `PaymentSettlement` keeps the news by `pi_` id and compares later, as `RefundNews` already did. Found because `TopUpRecoveryTest` failed now and then; `aPaymentHeardBeforeThePaymentIntentIsKnownStillCounts` now triggers it every time. Not versioned with `getVersion`: nothing is deployed, so no old histories exist.
- Who: you (keep the first two; the third in the same PR); Claude (the how).

## S-5. KYC design (issues #9, #10)

**S-5.1 Onboarding flow:** submit (sync, 201 Submitted) → verify (async, from the outbox event) → `KycVerified` or `KycRejected` → wallet-service and notification-service react.
- Verification is triggered by kyc-service consuming its own `KycApplicationSubmitted`. That's crash-safe: if the service dies after submitting, the event is still in the outbox.
- Rejected: an in-process call after submit.
- Src: #10, `m1-features.md`.

**S-5.2 Events carry ids and facts only, never PII or reasons.**
- `KycVerified` = `{customerId, verifiedAt}`. The issue's `displayName`/`phone` were dropped: phone was cut in #6, and Wallet keeps no name.
- `KycRejected` = `{customerId, rejectedAt}`, with **no reason**. The topic is shared (S-2.4), and `DUPLICATE_PAN` must never leak. The Customer reads the visible reason from `GET /current`, the one source of truth.
- `KycReviewRequired` = `{customerId, applicationId, rejectionCount, reachedAt}`.
- Rejected: your first ideas, which were a reason "only if Customer-visible" and putting past rejections or evidence references in the review event.
- Who: agreed (#10 Q1–Q3). Src: `m1-features.md` Events.

**S-5.3 No PAN check at submission.**
- Why: refusing a PAN that's Verified elsewhere would be an **oracle**, telling an attacker which PANs are on FlowPay. The check happens at verification, and the result is hidden.
- Src: `m1-features.md`.

**S-5.4 A PAN is unique among Verified applications only, enforced by the database.**
- Why only Verified: full uniqueness would lock the real owner out after someone else's failed attempt with their PAN.
- The loser of a duplicate is Rejected `DUPLICATE_PAN`, a reason the Customer never sees.
- Who: agreed (#6, #10 Q5). How: I-5.4.

**S-5.5 Abuse controls: a growing Cooldown after each rejection (1h, 24h, 72h, 7d), and Review Required after 5 rejections.**
- They count per Customer, not per PAN, so switching PANs doesn't reset them. `DUPLICATE_PAN` counts too.
- Why (your words on `DUPLICATE_PAN`): it gives the real owner time to act and slows a fraudster. If a fraudster verified first, the real owner is the one rejected; repeated attempts take them to Review Required, which is the intended escalation.
- Review Required is **derived** from history, not stored, so "one open application per Customer" must be a DB constraint for the count to be reliable.
- Who: you (#9 D1, #10 Q6).

**S-5.6 Four submission refusals with distinct codes**, checked in this order:
1. 409 `KYC_ALREADY_VERIFIED`.
2. 409 `KYC_REVIEW_REQUIRED`.
3. 409 `KYC_APPLICATION_OPEN`.
4. 429 `KYC_COOLDOWN` with `Retry-After`.
- Who: you (#9 D1).

**S-5.7 Individuals and adults only: PAN 4th character `P`, age 18 to 120.**
- Why: companies and trusts can't open a personal wallet, and a minor would need a guardian flow that doesn't exist.
- Src: #9.

**S-5.8 Applications are immutable once submitted (no edit, no withdraw) and all kept as an audit trail.**
- Why: every field is an input to verification.

**S-5.9 PII is protected at rest and never leaves the service.**
- Evidence is encrypted. The PAN is compared through a keyed hash (an HMAC).
- No PII appears in events, logs or responses.
- Details: I-5.8.

**S-5.10 Deferred:** admin review, Blocked, the evidence purge job, key granularity, withdrawal, erasure, documents, the oldest-Submitted metric, and a circuit breaker.

**Likely questions**
- *"Design KYC onboarding for a wallet."* → S-5.1, then S-2.1, S-2.2, S-4.6 and S-5.2.
- *"How do you stop someone verifying with another person's PAN?"* → S-5.4, S-5.5 and the trust assumption in S-1.6.
- *"Why isn't the rejection reason in the event?"* → S-5.2.

## S-6. Security model

**S-6.1 Zero trust: every service validates the JWT itself.** The planned gateway is not a security boundary. Customer ID = the token's `sub`.
- Rejected: gateway-only validation with an `X-Customer-Id` header, because anything that reaches a service directly could pose as any Customer. Opaque tokens with introspection, because they mean a network call per request.
- Cost: revocation only takes effect when a token expires (5 minutes). `aud` isn't checked yet.
- Src: ADR-0009.

**S-6.2 Authorization is pure policy functions in a shared library, enforced in each service.** Deny by default.
- Another Customer's resource returns **404, not 403**, so ids can't be probed.
- Rejected: Keycloak Authorization Services (rules hidden in realm config), OPA or Cedar (rules don't change faster than deploys), and a central authz service.
- Src: ADR-0010.

**S-6.3 Keycloak is the identity provider.** Self-registration gives the `customer` role, and `ops` is assigned by hand. The API client (Bruno) uses authorization code + PKCE.
- Src: #2.

**Likely questions**
- *"Why validate tokens in every service if there's a gateway?"* → Defence in depth.
- *"403 or 404?"* → 404, to stop probing.
- *"Revocation?"* → Short-lived tokens. It's an accepted window, and you can name it.

## S-7. Notification and Wallet design

**S-7.1 A notification's text is rendered when the event arrives and stored.** A later template change never rewrites what a Customer was told. Notification publishes no events.

**S-7.2 Notifications are deduplicated per event and recipient.** The recipient is in the key because later Transfer events notify two Customers.

**S-7.3 The Wallet holds no name and no PII.** Handles are random, readable words (`lucky.comet.04217@flowpay`), and a used Handle is never reassigned.
- Rejected: `slug(displayName)`, because there's no name.

**S-7.4 `WalletProvisioned` = `{walletId, customerId, handle}`.** Balances live on Ledger Accounts, never on the Wallet.

## S-8. Platform and operations

**S-8.1 Shared technical code lives in `libs/platform`: security, errors, outbox, inbox, consumers, authz. Never domain code.**
- Src: #1, #4.

**S-8.2 Observability: one trace spans kyc → Debezium → Kafka → consumers.** `traceparent` travels in the event headers. Logs carry the `traceId`, and Grafana's stack (Tempo, Loki, Prometheus) stores them.
- Src: #4, #13.

**S-8.3 Each service ships as one container image, from one shared Dockerfile.** The local stack runs in Docker Compose.

## S-9. Not decided yet ("what's next?" questions)

- **Lighter infrastructure for the deployment (measured 2026-12-29, you asked).** Full e2e stack after the same load, swap included, one run each: 4,434 MB as it is; the six services 2,019 MB, lgtm 757, Keycloak 587, Kafka Connect 327, Postgres 290, kafka-native 234.
  - ~~Redpanda in place of Kafka: 103 MB, no code change, money and events right. Tried in `dev-container` mode only.~~ Dropped after the failure drills: S-4.10. `kafka-native` is for development only; the JVM image took 282 MB.
  - Debezium Server: about 272 MB for one process before its connector even ran (I didn't get it fully configured), and it runs one connector per process; we have three. Worse than one Kafka Connect, which takes about 250 MB with a 192 MB heap.
  - Redpanda Connect's `postgres_cdc`: needs an enterprise licence.
  - Services: Java 25's AOT cache (Dockerfile only) starts them in 1 to 5 s instead of 2 to 11, for an image about 90 to 140 MB larger. With it, compact object headers and a 192 MB heap they take 1,795 MB (11% less). A smaller heap barely helps: in wallet only 86 MB of about 390 is heap, the rest is loaded classes and compiled code.
  - **GraalVM native: rejected (you, 2026-12-29: "too much work for minimal ROI").** Tried on a throwaway copy with Oracle GraalVM 25. notification-service started in 0.19 s and used 65 MB idle (about 10 s and 300 MB after load on the JVM). Why not: it took 6 minutes and 6 GB to compile; wallet ran out of memory after 24 minutes and payment did too, on a 6 GB Docker. What reflection uses must be recorded from a real run (GraalVM's agent, on the e2e tests), so a path the tests miss can compile and then fail in production, and in a payments app that is the rare refund or dispute path. Temporal's own native settings clash with Boot's logging, and beans are fixed at build time. A fast start matters little for services that run all the time, and an 8 GB server fits the stack without it. Not measured: native under load, or wallet and payment running at all. Chosen instead, for the deployment: the AOT cache.
  - Keycloak with a 256 MB heap: 489 MB.
- **Restoring a Postgres backup needs a plan for Debezium's stored position.** Found by accident: with a database older than the position kept in Kafka, Debezium skips new events until the WAL passes that position, reports RUNNING and logs nothing; `ReplicationSlotAlerts` sees a healthy slot. Reset the connectors' offsets as part of any restore.
- Service-to-service auth (client credentials or token relay), and the `aud` check (ADR-0009).
- ~~The API gateway's design (M4 since S-10.1).~~ Decided in S-40.
- Avro/Protobuf and a schema registry (ADR-0002).
- ~~payment-service sagas for top-up and payout (ADR-0001).~~ Top-up decided in S-16 (Temporal, ADR-0013); payout out of scope (S-28.2).
- A circuit breaker on the Identity Registry.
- KMS or envelope encryption, and key rotation.
- The production migration job itself (S-3.7 decides that it exists, not how it runs).
- Wallet's local view of KYC once KYC can be revoked (ADR-0003).
- Stacked Limit Windows (a daily and a monthly Limit side by side, as RBI's monthly PPI rules suggest): one row per (tier, Limit, window) instead of columns. Deferred by S-13.1. A "monthly" one must be a rolling 30 days or a calendar month; `LimitTierRepository` refuses month intervals today.
- ~~M3, real bank Funding: a Declined Funding means "nothing moved", but with a real bank debit the money may already have left the Customer's bank when `FundWallet` declines (Balance Cap, Funding Limit). Pre-check at initiation, or a refund path on decline.~~ Both, decided in S-16.6 and S-16.8.

## S-10. Roadmap

**S-10.1 Core money first: M2 = P2P money (Wallet ledger, Transfers, Limits), M3 = Pots, M4 = API gateway. Extra features come only after the core is done.**
- Why: a wallet is judged on moving money correctly. Each milestone ships end to end (API → events → Notification) before the next starts, as M1 did.
- Limits are in M2, not later: a Transfer must check them before it moves money. A limit is one of the reasons for a Declined Transfer, and the Balance Cap also refuses Funding. Adding the checks later would mean reopening the Transfer transaction and its concurrency design (S-3.6) after the fact.
- The gateway comes last among the core milestones. That's safe because it isn't a security boundary: every service validates its own tokens (ADR-0009).
- Rejected: Limits in their own milestone after Pots (Claude's first guess, 2026-11-10). Transfers would ship without the checks that define a Declined Transfer, and then need retrofitting.
- Cost: M2 is the biggest milestone (ledger, concurrency, Limits). It has to be split into end-to-end slices.
- Later, not core (after M4): Customer reports, AI-assisted AML monitoring over those reports, payment links with an embedded amount, recurring payments.
- Who: you.
- Src: design discussion 2026-11-10.
- Amended 2026-11-19 (you): Pots are shelved; M3 is Stripe pay-in only (S-16.1).

**S-10.2 M2 scope: dev-only Funding, Transfers, Limits, Activity, and `Idempotency-Key` on money-moving POSTs. Real bank Funding (a payment gateway such as Stripe) is core but goes in M3, next to Pots. Small features (the one-time Handle change) go at the end.**
- Funding is in M2 because every Wallet starts empty: without a way for money to come in, a Transfer can't be shown end to end. M2 uses the dev-only Funding trigger and the Funding Clearing System Ledger Account (ADR-0001).
- A real payment gateway is part of the core ("money in from the Customer's bank"), but it lives in a separate payment-service, an anti-corruption layer (ADR-0001). That's a design of its own, and M2 doesn't need it. It goes in M3, to be designed when M3 starts.
- Activity is in M2: without it, a Customer can't see their money movements, including Declined Transfers.
- Idempotency keys: the user's idea, parked during M1, is confirmed for M2's money-moving POSTs. Their exact behaviour gets designed with the Transfer.
- Ordering rule: major features first, minor ones at the end.
- Who: you (Funding in M2 and the Idempotency-Key were agreed after Claude pointed out the gaps).
- Src: design discussion 2026-11-10.

**S-10.3 Each Ledger Account records the Wallet it belongs to. The Balance Cap is the sum of that Wallet's Customer Ledger Accounts, so it is built in its final form in M2 and Pots need no change to it in M3.**
- Why: the cap limits what a Wallet *holds*, and what it holds is its Ledger Accounts. Whether an account backs the Main Balance or a Pot doesn't matter to the cap. The dependency runs Pot → ledger, never ledger → Pot. M3 adds a Ledger Account per Pot, and the same query counts it automatically.
- Testable in M2: give a Wallet a second Customer Ledger Account in a test, and the cap must count both.
- Rejected: creating the `pot` table (and its jOOQ classes) in M2 with no Pot features, so the cap could join to it (the user's first proposal). It either designs the Pot schema two milestones early, without M3's design session, or adds a placeholder that M3 changes anyway. The table would also stay empty in M2, so the cap's Pot branch couldn't be tested properly.
- Cost: an ownership column on every Ledger Account, which System Ledger Accounts leave empty. It changes the direction planned in `wallet-service/docs/schema.md` ("customer_id stays on wallet alone"). Update that doc in M2's schema change.
- Who: agreed (Claude proposed it as an alternative; the user had reached the same idea and chose it for modularity).
- Src: design discussion 2026-11-10.

**S-10.4 M2 is seven end-to-end slices, in order: schema design session (#33) → idempotency keys in `libs/platform` (#34) → ledger + dev Funding (#35) → Transfer by Handle (#36) → Limits (#37) → Activity (#38) → end to end (#39). Provisioning creates the Main Balance Ledger Account in the same transaction as the Wallet. M2 merges as one milestone, like M1.**
- Why this order:
  - Idempotency comes before the ledger. It doesn't depend on the ledger, and this way no money-moving POST ships without it.
  - The ledger ships together with Funding, its simplest real use (two Postings), because the ledger on its own has nothing to demo.
  - Limits get their own slice after Transfer to keep the PRs reviewable. #33 designs the Transfer transaction with the Limit checks already in it, so #37 fills a planned place rather than retrofitting one (S-10.1's concern).
- Ledger Account at provisioning (the user's call): a Wallet must never exist without its Main Balance Ledger Account, so `ProvisionWallet` creates both atomically. The Kafka listener and inbox don't change, only the use case. #33 decides how M1's existing dev Wallets get their account.
- Merging: the branches are stacked, the user tests and reviews all of M2 in Bruno, then it merges at once.
- Rejected: Limits inside the Transfer slice (one very large PR); a separate "ledger only" slice (nothing end to end to show).
- Who: Claude (the slicing; the user reviewed it and accepted); you (the Ledger Account at provisioning).
- Src: #33–#39, design discussion 2026-11-10.

## S-11. M2 ledger and money design (#33)

From the #33 grilling session (2026-11-10). The schema is `V3__ledger_and_transfers.sql` on `m2/schema`; details in I-10.

**S-11.1 Each Ledger Account stores its balance, updated under the row lock in the same transaction as its Postings. A scheduled reconciliation job checks it against the Postings and never corrects anything.**
- Why: the Transfer already locks the account row (ADR-0006), so the balance on that row is exactly what "never negative" is checked against, under the lock. Summing every Posting on every Transfer grows with the account's history.
- The balance lives on `ledger_account`, never on `wallet` or `pot` (ADR-0006).
- Rejected: balance derived by `SUM(posting.amount)` only (O(history) per Transfer); balance on `wallet` (the user's first wording): Pots and Funding Clearing would need balances elsewhere, the Ledger would lock rows in several tables with no single lock order, and "never negative" would be three CHECKs.
- Cost: two copies of the truth, hence the reconciliation job (S-11.11).
- Interview: "stored or derived balance?" Both: stored for the hot path, derived for the audit.
- Who: you (stored + check); Claude corrected the location.

**S-11.2 Ledger Accounts point to their Wallet (`wallet_id`), and a `kind` says what each one is: `MAIN_BALANCE` (Customer), `FUNDING_CLEARING` (System), `POT` in M3.**
- Why: the Balance Cap stays `SUM(balance) WHERE wallet_id = ?` forever (S-10.3). The Main Balance is found by `kind` (one per Wallet, unique index), and Funding Clearing by `kind` + currency, with no hard-coded id. The database enforces "Customer kind ⇔ has a Wallet" and "only Customer accounts can't go negative".
- Rejected: (A) `wallet.ledger_account_id` + `pot.ledger_account_id` (the user's first proposal): the cap would need a join to `pot`, so M3 would change it. (C) both directions: a circular foreign key.
- Who: agreed (the user's `kind` field idea; option B chosen together).

**S-11.3 Three levels: a business record (`transfer`, `funding`, later Pot movements) → one `journal_entry` → its `posting`s. A Completed record has exactly one Journal Entry; a Declined one has none.**
- Why the Journal Entry exists, though it holds only an id and `posted_at`:
  1. It's the group whose Postings sum to zero. Without it, `posting` grows a foreign key per feature (`transfer_id`, `funding_id`, `pot_deposit_id`…) and "sums to zero" groups by whichever is set.
  2. The ledger stays independent: its one entry point posts a Journal Entry and never learns what a Transfer or Pot is (ADR-0006, S-10.3's direction).
  3. It's the one immutable, append-only record. A refund later is a new Journal Entry, not an edit.
- Every movement is double entry, Funding included: Funding Clearing −, Main Balance +.
- Rejected: Postings pointing straight at `transfer` (the user's first proposal; they first counted two Journal Entries per Transfer, mixing up Journal Entries and Postings); a polymorphic `posting(source_type, source_id)`, which can't have a foreign key.
- Interview: "what does a journal entry hold that a transfer doesn't?" Nothing business-wise, and that's the point: it's the ledger's own key.
- Who: agreed (Claude explained, the user accepted).

**S-11.4 Pots hold real ledger money, not earmarks: each Pot gets its own Ledger Account, and Pot Deposits and Withdrawals get their own tables in M3. Funding is its own table too, never a Transfer.**
- Why: with an earmark, "only Main Balance money can be sent" becomes a calculation across tables; with an account, it's the non-negative CHECK on one locked row. A Transfer is Main Balance → Main Balance by definition, so `transfer` names Wallets only.
- The bank-level truth: all Customers' money sits pooled in FlowPay's bank account; the ledger is the record of who owns what. Funding Clearing's negative balance is the total that entered from outside.
- Who: agreed (the user's question; Claude explained CONTEXT.md's existing rule).

**S-11.5 A Transfer is Completed or Declined in one transaction; there is no Pending. A Declined Transfer is committed with its reason; a technical failure rolls back and records nothing.**
- Who: you.

**S-11.6 Wallet status: `OPEN`, `FROZEN`, `CLOSED`. Anything but OPEN blocks sending, receiving and Funding. FROZEN can return to OPEN; CLOSED is final and only for an empty Wallet.**
- In M2 nothing sets FROZEN or CLOSED; tests insert them.
- Deferred: who changes the status, the transitions, and closing a Wallet that still holds money (an AML case: money moved to a System account for seized funds under a legal process). "Close only when empty" spans tables, so it will be Java under a lock.
- Who: you (the states); Claude (deferring the lifecycle).

**S-11.7 Decline codes are a fixed list. The database stores the precise reason; the sender sees their own reasons and one generic `WALLET_RECIPIENT_CANNOT_RECEIVE` for any recipient-side reason. The recipient is never told about a declined incoming Transfer.**
- Transfer codes: `WALLET_INSUFFICIENT_MAIN_BALANCE`, `WALLET_TRANSFER_MAXIMUM_EXCEEDED`, `WALLET_OUTFLOW_LIMIT_EXCEEDED`, `WALLET_INFLOW_LIMIT_EXCEEDED`, `WALLET_BALANCE_CAP_EXCEEDED`, `WALLET_SENDER_NOT_OPEN`, `WALLET_RECIPIENT_NOT_OPEN`. Funding: `WALLET_BALANCE_CAP_EXCEEDED`, `WALLET_NOT_OPEN`.
- Renamed 2026-11-12 with the `WALLET_` context prefix (0.16, I-13.13); first decided without it.
- Not a Declined Transfer at all (no row): unknown Handle (404), sending to yourself (422), a malformed amount (422).
- Why the generic code: a launderer who learns "the recipient is full" or "frozen" just switches to another mule. Telling the recipient would tip off an accomplice ("tipping off" is the AML term).
- Who: you (privacy, with the AML reasoning); Claude (the code list, at your request).

**S-11.8 Customers can see their own four Limits and how much of each they've used (`GET /v1/wallets/me`).**
- Why: real wallets publish their caps (RBI requires it for PPIs), and a launderer can probe them anyway. Hiding them is security by obscurity. The protection is S-11.7: not knowing which recipient failed for what reason. A genuine recipient sees they're near their own cap without a per-Transfer notification.
- Rejected: hiding a Customer's own Inflow Limit (the user's first instinct, to stop inferring the recipient's).
- Who: agreed.

**S-11.9 Limits come from a `limit_tier` table (all four Limits per tier), referenced by `wallet.limit_tier`. Every Wallet is `REGULAR` in M2. Only migrations change it, and a Declined record stores the broken Limit's value.**
- Why a reference, not a copy: a Limit change is an app-wide business decision and should apply to everyone at once. Why migrations only: git history is the audit trail. Why store the value: a later raise mustn't make an old decline look wrong.
- Rejected: Limits in config or constants (no path to tiers); copying values onto each Wallet; triggers on the table (CHECKs are enough).
- Cost: KYC doesn't produce tiers yet; that's a later KYC change.
- REGULAR amounts (Claude, for review): Transfer Maximum ₹50,000, Outflow ₹1,00,000, Inflow ₹2,00,000, Balance Cap ₹2,00,000 (RBI's full-KYC PPI cap).
- Who: you (tiers, reference, migrations-only, storing the value); Claude (the amounts).

**S-11.10 Idempotency keys: per Customer, required on money POSTs, kept 24 hours. The key row is the money transaction's first write; a concurrent duplicate waits on it, then replays the stored response.**
- Stored: request hash (method + path + body) and the response, not the request body. A replay returns exactly what the first call returned, plus `Idempotent-Replayed: true`.
- Why blocking: our money transactions are short and local (ADR-0006 forbids remote calls in them), so the wait is milliseconds, capped by `lock_timeout` → 503. If the first rolls back, the duplicate runs as new.
- Rejected: an immediate 409 via a separately committed "in progress" row (Stripe's design, for requests that call outside systems for seconds): two transactions, and stuck rows if the process dies in between. This deviates from #34's text (0.12).
- Who: you (required, 24 h, the hash); Claude recommended blocking when asked, you accepted.

**S-11.11 Reconciliation never corrects data. It records each mismatch in `ledger_discrepancy`, a metric alerts in Grafana, and a human resolves it.**
- Checks: each account's balance = SUM of its Postings; each Journal Entry sums to zero; all balances together sum to zero (a closed system).
- Why: correcting financial data in a job destroys the evidence (the user's principle).
- Rejected: a Kafka topic (the user's first idea): nothing consumes it. Freezing the account on mismatch: deferred until Wallet status changes exist.
- Who: you (never auto-correct); Claude (the table, metric and checks, after you asked how it's done).

**S-11.12 A Declined outcome is a returned value; exceptions always roll back.**
- How: the use case returns a sealed `Completed | Declined` and commits normally; the controller maps Declined to a 422 Problem (ADR-0012).
- Rejected: throwing a business exception listed in `@Transactional(noRollbackFor = …)` (the user's proposal). An inner `@Transactional` without the same setting marks the transaction rollback-only, so the outer commit fails with `UnexpectedRollbackException` and the Declined row disappears. Anything written before the throw commits. The Problem response is built after the commit, so #34 can't store it in the same transaction.
- Who: agreed (the user was unsure, Claude explained, the user accepted).

**S-11.13 M2 events: `TransferCompleted` (both Customers), `TransferDeclined` (sender only, sender-facing reason), `FundingCompleted`, `FundingDeclined` (the owner). They carry `customerId`s, Handles and amounts as strings.**
- Why vague `TransferDeclined`: its only consumer is notification-service. Carrying the precise reason would make notification-service enforce wallet's privacy rule. Split into a public and an internal event only when a second consumer needs the precise reason (the user's reasoning).
- Notification types are per Notification, not per event: `TRANSFER_SENT`, `TRANSFER_RECEIVED`, `TRANSFER_DECLINED`, `FUNDING_COMPLETED`, `FUNDING_DECLINED` (Claude: five, not four).
- Who: you (recipients, vagueness); Claude (fields, the five types).

**S-11.14 (Handle part superseded by S-12.13: Transfers store both Handles, and that is what is shown) Activity reads `transfer` and `funding` directly (`UNION ALL`), with keyset pagination on `(created_at, id)`. It shows the counterparty's current Handle; Transfers don't store the Handle used.**
- Why: a read model means a projection, lag and a rebuild story, which only pays off at a scale we don't have. The Handle is for people; the system identifies Wallets by id.
- Cost: after a Handle change, old Activity shows the new Handle, while old Notifications keep the Handle from when they were sent.
- Who: you (cursor pagination, no stored Handle); Claude (direct queries).

**S-11.15 M1's dev data is wiped, not backfilled, and the migration has no guard against old rows.**
- Why: it's throwaway local data; a two-way door.
- Who: you.

## S-12. Transfer design (#36)

From the #36 design session (2026-11-12). Built on `m2/transfer`; code details in I-14.

**S-12.1 `POST /v1/transfers` sends a Transfer; `GET /v1/transfers/{id}` reads one. A Transfer is its own resource, not a sub-resource of a Wallet. Activity, a list of every money movement, will live under the Wallet (`/v1/wallets/me/…`, named in #38).**
- Why: a Transfer has two parties, so it belongs to neither Wallet's URL. Stripe and most payment APIs do the same. Activity is "my Wallet's history" and holds more than Transfers (Fundings, later Pot movements), so it can't be called `…/transfers`.
- The GET ships with #36, so the 201's `Location` points at something real.
- Rejected: `/v1/wallets/transfers` (the user's first idea): it reads as "the Transfers of all Wallets".
- Who: you (the split, GET in #36); Claude (the Activity naming fix).

**S-12.2 The request is `{recipientHandle, amount, currency, note?}`. `currency` is required (ADR-0004), and `amount` is a decimal string.**
- Note: optional, at most 100 Unicode code points (an emoji counts as 1), trimmed, blank stored as none, no control characters or line breaks (a 422 otherwise). It travels in `TransferCompleted`, so the recipient's notification can show it.
- Why 100: UPI's ~50 is often too short for a sentence; several hundred doesn't fit a notification line.
- Cost: notification-service keeps its own copy of Customer-written text; deleting a note means both services.
- Who: you (currency, a note with a limit, the note in events); Claude (100, the text rules).

**S-12.3 A Completed Transfer answers 201 with the Transfer and a `Location`. A Declined one answers a 422 problem whose `code` is the sender-facing reason and whose `transferId` names the row (S-11.12, same as Funding). The response carries data, never a message: the app writes the wording.**
- Notifications are a separate, asynchronous channel (S-11.13), not part of the HTTP answer.
- Who: agreed (the user first mixed the response with Notifications; Claude separated them).

**S-12.4 A Transfer is shown from the caller's side: `direction` (`SENT` or `RECEIVED`) and `counterpartyHandle` (the other party's Handle when the Transfer was made, S-12.13; first decided as the current one), plus the amount, note, status and time. The precise decline reason is mapped to the sender-facing one in one place, used by POST, GET and `TransferDeclined`.**
- Why one mapping: three copies would drift, and a GET a week later returning `WALLET_RECIPIENT_NOT_OPEN` would leak S-11.7 through the back door.
- Who: you (same view, direction from the caller); Claude (the single mapping).

**S-12.5 Only the sender, or the recipient of a Completed Transfer, can read it. Everyone else gets 404, never 403. The rule is in the query (`sender = me OR (recipient = me AND status = 'COMPLETED')`), so no row means 404 in every case.**
- Why 404: a 403 confirms the Transfer exists. The recipient of a Declined Transfer gets the same 404 as a stranger, so they can't tell "declined to me" from "doesn't exist" (S-11.7).
- Why in the query: a check in Java can be forgotten on the next read path. This is object-level authorization; OWASP lists its absence (BOLA) as the #1 API risk.
- Who: you (sender or recipient, not the recipient of a Declined one); Claude (404, the rule in the query).
- Interview: *"How do you stop one user reading another's transfer?"* → the rule in the query, and 404 for anything the caller may not see.

**S-12.6 Every check on the sender's side runs before any check on the recipient's side: Transfer Maximum (before the locks) → lock → sender not OPEN → insufficient Main Balance → Outflow → recipient not OPEN → Inflow → Balance Cap. The first failure is recorded. Amends I-10.5, which didn't place the status checks and put Outflow next to the recipient's checks.**
- Why: if any recipient-side check comes before a sender-side one, a sender can probe a recipient for free. With ₹0 (or an exhausted Outflow Limit), sending ₹1 answers either "insufficient" or "cannot receive", nothing moves, and it repeats against any Handle. In this order a recipient-side answer reaches only a sender whose Transfer would otherwise have gone through: they must hold the money and the Outflow room, and if the recipient is fine the money really moves, is recorded and counts against their Outflow.
- Why statuses after the locks: a status read before them could be stale when we post (as in Funding, I-13.7).
- Within the recipient group the order only picks the stored (audit) reason; the sender sees `WALLET_RECIPIENT_CANNOT_RECEIVE` either way. Status first, as the most serious fact.
- Rejected: the user's first order, status checks for both Wallets first, then the balance (leaks a frozen recipient to a ₹0 sender); the second, recipient not OPEN before Outflow (leaks to a sender with an exhausted Outflow Limit).
- Who: agreed (the user: after the locks, earliest failure wins; Claude: the two leaks and the grouping).
- Interview: *"Does check order matter if the error is generic?"* → yes: order decides whether the sender learns the recipient can't receive at all.

**S-12.7 Cases that are not a Transfer (no row, nothing stored under the idempotency key, I-12.3):**
- The caller has no Wallet: `409 WALLET_NOT_PROVISIONED`. The request is fine; the caller's state doesn't allow it yet, and it clears once KYC verifies them.
- Unknown Handle: `404 WALLET_HANDLE_NOT_FOUND`. Sending to yourself: `422 WALLET_SELF_TRANSFER`. The app tells cases apart by `code`, not status.
- A retired Handle doesn't resolve; it's the same 404. People change a Handle to get away from someone (harassment, a leaked Handle); forwarding would undo that. A Handle is never reassigned, so refusing it can't misdirect money. Only `wallet.handle` is looked up, never the `handle` history.
- Input is lowercased and trimmed before lookup (`Lucky.Comet.04217@FlowPay` works, like UPI addresses); a Handle without `@flowpay` is a 422, so the domain part keeps its meaning if other address domains ever arrive.
- Rejected: 404 for a missing sender Wallet (Funding's answer under `/wallets/me`; under `/v1/transfers` it reads as "no such Transfer").
- Who: Claude (the user delegated all four).

**S-12.8 Handle enumeration is an accepted cost in M2. Any Customer can learn whether a Handle exists (404 or not), and Handles are guessable (adjective.noun.5 digits). A Handle exists to be shared, and wallet-service holds no name or PII, so existence is all that leaks. Bulk guessing is a rate problem: per-Customer rate limits go to the API gateway (M4).**
- Who: Claude (the user delegated it).

**S-12.9 Transfer events go on their own topic, `flowpay.wallet.transfer`, keyed by the Transfer's id (ADR-0011: one topic per aggregate type, keyed by its id). notification-service subscribes to it.**
- What the key gives up: nothing within a Transfer (it is decided once, so each key carries exactly one event). Across one Wallet, a Funding on `flowpay.wallet.wallet` and a Transfer on this topic can arrive in either order. Acceptable because events carry no balance (I-13.8): "you sent ₹300" is true in either order.
- Rejected: keying by the sender's Wallet on `flowpay.wallet.wallet` (orders the sender's events, not the recipient's); one event per Wallet (two contracts and two dedupes for no consumer that needs it).
- Revisit when: a consumer needs one Wallet's full history in order (a balance projection, statements).
- Who: you (topic, Transfer id as key); Claude (what it gives up).

**S-12.10 #36 builds the Transfer's checks as one ordered chain in one place. It fills in the statuses and the balance and marks the exact spots for Transfer Maximum, Outflow, Inflow and Balance Cap; #37 adds those four without moving anything.**
- Who: Claude (the user delegated it).

**S-12.11 The acceptance criteria are tested against a real Postgres: many opposite-direction Transfers at once all finish with no deadlock and money conserved; 20 concurrent ₹10 Transfers from ₹100 give exactly 10 Completed, 10 Declined, ₹0 left; a key sent twice (in sequence and at once) gives one Transfer and one Journal Entry; the Notifications go to the right Customers with the sender-facing reason.**
- Who: Claude (the user delegated it).

**S-12.12 A frozen or closed Wallet's own money movement is a recorded Decline (422, a row, in Activity), not an ADR-0010 authorization gate (403). Resolves 0.17; ADR-0010's "frozen Wallet" example is replaced.**
- Why (the user): it should show in Activity for an investigator. Attempts to move money after a freeze are themselves AML evidence: when, how much, to whom. A 403 rolls back and records nothing.
- ADR-0010's own test agrees: a frozen Customer may send in general, just "not in this state", which the ADR calls a domain rule. Only its example was wrong.
- Cost: every attempt while frozen writes a row; a frozen account hammering the endpoint grows `transfer`. A rate-limit problem for the gateway (M4).
- Who: you (the decline, the reason); Claude (the ADR's own test, the cost).

**S-12.13 A Transfer stores both parties' Handles as they were when it was made (`sender_handle`, `recipient_handle`, each a foreign key to `handle`), and that is what each party is shown of the other, in GET and in Activity. Resolves 0.18.**
- Why: with the current Handle shown, a Customer who changed Handle to get away from someone would have the new one read off any old Transfer, which undoes S-12.7. It is also how statements work: a record shows what was true then.
- Rejected: current Handles (S-11.14's choice; "the Handle is for people", but people include the one being avoided).
- Bonus: the GET no longer joins the current `handle` rows, so a Wallet briefly without a current Handle during a future change can't make its Transfers vanish (a review finding). Notifications and Activity now agree.
- Cost: two text columns per Transfer.
- Who: you (as it was); Claude (the columns and foreign keys).

## S-13. Limits design (#37)

Already decided and not reopened: values in `limit_tier`, REGULAR amounts (S-11.9); decline codes and what the sender sees (S-11.7); check order (S-12.6); SUMs after the locks and their indexes (I-10.4); decision time after the locks (I-14.5); Customers see their own Limits (S-11.8).

**S-13.1 The Limit Window is a rolling 24 hours, stored per tier as `limit_tier.limit_window interval NOT NULL` (`CHECK (limit_window > interval '0')`), shared by Outflow and Inflow. A Transfer counts while `created_at > now - limit_window`: the window is half-open, `(now − window, now]`.**
- Amended by the #37 review (I-15.8): the query has **no** `created_at <= now` bound. Under the locks every row there was decided first and must count, even if another instance's clock (or one stepped back) dated it a little after this `now`; the bound would drop it and let the Limit be passed.
- Why per tier: the window is part of a tier's policy like its amounts, and S-11.9's migrations-only rule covers it. `now` is the decision time read after the locks (I-14.5).
- The check is a filtered `SUM(amount)` for one Wallet, not a `GROUP BY`; the new Transfer's own amount is added before comparing.
- Rejected: an app-wide config value or constant (no path to tiers); stacked daily + monthly windows (deferred to S-9).
- Cost: V3 edited in place again (M2 is unmerged); local DBs need a reset.
- Who: you (24 hours, rolling, per tier); Claude (half-open bounds, the column, one shared window).
- Interview: *"Daily limit or rolling window?"* → rolling: a midnight reset lets someone send twice the limit across 00:00.

**S-13.2 Outflow and Inflow count only Completed Transfers. Funding does not count towards the Inflow Limit: it gets its own Funding Limit (a load limit), decided now and built in M3 with real bank Funding. In M2, Funding is bounded by the Balance Cap only.**
- Why only Completed: a Declined Transfer moved no money.
- Why a separate Funding Limit (the user's concern: laundered money loaded from a bank): Funding comes from a KYC'd bank account in the Customer's own name, with a traceable source; P2P inflow comes from third parties (the mule risk). Different risks, different numbers. One shared limit would let each block the other (a top-up stops a friend paying you) without stopping laundering, and would blur CONTEXT.md's "received in Transfers".
- M3 shape: `limit_tier.funding_limit` over the same `limit_window`, code `WALLET_FUNDING_LIMIT_EXCEEDED`, shown to the owner (no counterparty to protect, I-13.7), next to the name-match and source-of-funds checks that actually stop laundered money.
- Rejected: Funding inside the Inflow Limit (the user's first answer); a Funding Limit in M2 (a column, an index on `funding` and a code to guard a dev-only endpoint).
- Who: you (Completed only; Funding must be capped); Claude (a separate load limit, in M3; the user accepted).
- Kept by S-16.16 (2026-11-19): ₹1,00,000 over the tier's window, next to a new per-top-up maximum.
- Interview: *"Should top-ups count against the receive limit?"* → no: separate load limit, because own-bank money and third-party money carry different AML risk.

**S-13.3 Reaching a Limit is allowed; only exceeding it is declined. Every check is a strict `>`: `amount > transfer_maximum`, `used + amount > limit`, `held + amount > balance_cap`. Amounts compare with `BigDecimal.compareTo`, never `equals`.**
- Why: a limit is the largest amount allowed ("up to ₹1,00,000"), and the code must match the wording the app shows.
- The case is real: two ₹50,000 Transfers land exactly on a ₹1,00,000 Outflow Limit.
- Who: you (inclusive); Claude (compareTo).

**S-13.4 The Balance Cap check locks all of the gaining Wallet's Customer Ledger Accounts (the recipient's in a Transfer, the funded Wallet's in a Funding), in the same single `Ledger.lock` call, in its ascending-id order.**
- Why: every increase lands on the Main Balance today, so its lock alone would serialize them, but only by an unwritten rule (outside money enters only through the Main Balance). A later feature that pays straight into a Pot would make the cap race silently. Locking all the accounts doesn't depend on that rule.
- Only the gaining Wallet: the sender's sum only falls, and a racing decrease makes the check conservative, never wrong.
- Cost: one read of the Wallet's account ids before the lock; one more locked row per Pot. A Pot created during that read starts at ₹0, so missing it can't breach the cap.
- Rejected: Main Balance only (correct only by convention); locking the `wallet` row (a second kind of money lock outside the ledger, against ADR-0006).
- Who: you (all accounts, fixed order); Claude (only the gaining Wallet; the existing order).

**S-13.5 `GET /v1/wallets/me` gains `limits`: `window` (ISO-8601, `PT24H`), `transferMaximum`, `outflow` and `inflow` as `{limit, used, remaining}`, `balanceCap` as `{limit, held, remaining}`. Every amount is a `MoneyResponse`.**
- Why `remaining`: what a Customer wants is how much more they can send now, and the server does that maths so the app never repeats a rule. Why the window: an amount without its period means nothing, and S-11.8's transparency covers it. Why `held`: it equals `mainBalance` until Pots exist, then it's the figure the cap is about.
- `remaining` is clamped at ₹0 (a migration can lower a tier below what was used). "Used" comes from the same repository method the checks use, so the display and the decision can't disagree. The read takes no locks: a snapshot is fine for display.
- Corrected by the #37 review (I-15.8): that holds for Outflow and Inflow (`WindowTotalsRepository`). `held` is a SQL sum for display (`Ledger.held`) and an in-memory sum of the locked rows for the check (`LockedLedgerAccounts.heldBy`): same accounts, two code paths.
- Rejected: hiding the window (the user's first answer); a combined "can send now" figure (min of Main Balance, Transfer Maximum, Outflow remaining; easy to add later, and recipient-side checks can still decline under it).
- Who: you (limits, used, how much more); Claude (window, held, remaining clamp, one shared query).

**S-13.6 Tests against a real Postgres, with `TestBarriers` releasing Transfers at once:**
- As built (I-15.7, I-15.8): 8 at once with ₹5,000 of room, 5 complete, not 20/10: each request holds a pooled connection (10) while it waits on the lock (I-14.6).
- Outflow: ₹1,00,000 Limit, ₹90,000 already used in the window, ample balance; 20 concurrent ₹1,000 Transfers to different recipients give exactly 10 Completed and 10 Declined `WALLET_OUTFLOW_LIMIT_EXCEEDED` with `limit_value` 100000.00, and used = ₹1,00,000.
- Inflow: the mirror: 20 senders at once to one recipient with ₹10,000 of Inflow room; the sender sees `WALLET_RECIPIENT_CANNOT_RECEIVE`, the row stores `WALLET_INFLOW_LIMIT_EXCEEDED`.
- Balance Cap: a test gives a Wallet a second Customer Ledger Account holding money and shows the cap counts it, for Transfer and Funding.
- The window: a Completed Transfer older than the window no longer counts; one exactly at the edge doesn't count either.
- Why the concurrency tests matter even with correct locking (the user: "locking makes it sequential, so no worry"): the test is what proves the locking is correct. The bugs it catches are a SUM read before the lock, a decision time read before the lock (I-14.5), the cap locking only the Main Balance, or a change of isolation level. The post-lock SUM sees Transfers committed while it waited only because each statement takes a fresh snapshot under READ COMMITTED, which the idempotency template pins (`IdempotencyAutoConfiguration`). Under REPEATABLE READ the snapshot is taken at the first statement (the key insert), and the lock on a just-updated account fails with a serialization error instead: correct, but every contended Transfer would need a retry. The test guards both.
- Who: Claude (the user delegated it).
- Interview: *"Your locks serialize it, so why test concurrency?"* → the test proves the locks cover the read; a post-lock SUM sees fresh rows only because READ COMMITTED snapshots each statement.

## S-14. Activity design (#38)

Already decided and not reopened: Activity's meaning and what it includes (CONTEXT.md, #38 scope); Handles stored on the Transfer (S-12.13); a recipient never sees a Declined Transfer (S-12.12, ADR-0010); what a sender is told of a decline (`SenderDecline`, S-11.7); a feature reads others only through a narrow method (I-15.9, the user's rule).

**S-14.1 Activity reads no other feature's tables. It owns a port, `activity.domain.ActivitySource` (`page(walletId, before, limit)`), and each feature that owns movements implements it: Transfer twice (sent; received), Funding once, Pots in M3. ADR-0005's "read-only views query straight into response records" is amended: views still skip the domain model, but reach other features only through such ports.**
- Why: the user's rule from 0.21 applies to views too. jOOQ makes direct reads easy, but they tie Activity to Transfer's columns, statuses and visibility rules, the same coupling just removed from Limit.
- Why Activity owns the interface (option a), not Transfer/Funding publishing read methods that Activity calls (option b): the user's pick. Both were legal (no cycle forced it, unlike Limit). (a) keeps Activity unchanged when Pots join; the cost is that every money feature knows Activity exists. ADR-0005 allows the interface: more than one implementation is real.
- Who: you (no direct access; option a); Claude (the port's shape).

**S-14.2 Built from the business records (`transfer`, `funding`), not the ledger and not a read model. The list endpoint is `GET /v1/wallets/me/activity`; the detail is each movement's own endpoint, found by `id` + `kind` (`GET /v1/transfers/{id}` exists). `GET /v1/fundings/{id}` waits for M3, when Funding becomes a real Customer feature.**
- Why not the ledger: a Declined movement posts nothing, and the ledger holds no Handles, notes or reasons. The ledger says what balances are; the business records say what happened, which is what Activity shows.
- Why not a read model: worth it at many sources or heavy listing; there are two.
- Why `id` + `kind`, no `href`: the API has no links anywhere else.
- Who: you (list + detail split; business tables); Claude (the user delegated: Funding detail in M3, `id` + `kind`).

**S-14.3 Keyset (cursor) pagination for infinite scroll: 10 items by default, `limit` 1–50. Order `(occurred_at DESC, id DESC)`; the cursor is that pair, opaque (base64url), and the response is `{items, nextCursor}` with `nextCursor` null on the last page.**
- Why keyset: the user's UI is infinite scroll. Offset also drifts (a new movement at the top shifts page 2, so an item shows twice, which in a money history looks like a double charge), needs a `COUNT` for page numbers, and across two sources must fetch offset+N from each.
- Why `id` in the order: two movements can share a `created_at`; IDs are unique across both tables, so the order is total (acceptance criterion 1).
- Cost: no "jump to page N" or total count.
- Who: you (infinite scroll, keyset, ~10 per page); Claude (max 50, the cursor's content and encoding).
- Interview: *"Why not OFFSET?"* → drift under inserts at the top, and a merged multi-source feed makes deep offsets cost offset+N per source.

**S-14.4 Each item: `id`, `kind` (`TRANSFER` | `FUNDING`), `direction` (`IN` | `OUT`), `amount` (unsigned `Money`), `status`, `declineReason`, `counterpartyHandle` (Transfers only, as stored), `occurredAt`. The note and `limitValue` are detail-only.**
- Why kind + direction: easy to consume, and they grow apart (M3 adds a kind, not every combination).
- Why unsigned: matches `Money` everywhere else in the API; `direction` gives the sign.
- Why the stored Handle: a used Handle is never reassigned, so it can't point at someone else, and showing the current one would link a Customer's old and new Handles.
- Who: you.

**S-14.5 No Postgres RLS. "A Customer never sees another Customer's Declined Transfers" is held by structure and a test: the received-side source filters `status = 'COMPLETED'` (on the partial index that holds no Declined row), and the acceptance test checks a Declined A→B Transfer is in A's Activity and not in B's.**
- Why not RLS: `SendTransfer` runs as the sender but must read the recipient's Transfers for the Inflow Limit, and the Ledger locks two Wallets' accounts; a per-Wallet policy blocks both, so writers would need a bypass and RLS would guard only Activity. RLS earns its keep when less-trusted code shares the database; wallet-service is its only client. Also the pooling trap: `SET` without `LOCAL` leaks to the next request.
- Who: you proposed WHERE + RLS; agreed after Claude explained the clash.
- Interview: *"Would you use RLS?"* → as defence in depth when every transaction is scoped to one tenant; here writers legitimately read across Wallets.

## S-15. M2 end to end (#39)

Scope from #39: a Bruno Money flow for two Customers, a README demo next to M1's, and one trace for a Transfer spanning wallet-service → notification-service, with its logs in Loki.

**S-15.1 Bruno tests every Transfer outcome that can be rerun against a live stack: the happy path (balances move by the amount, both Activities show it, "sent"/"received" Notifications), an idempotent replay, Transfer Maximum, Insufficient Main Balance, unknown Handle, send to yourself, bad input (amount, scale, currency, missing `Idempotency-Key`), and who may read a Transfer.**
- Why: the user asked for "every kind of transfer and limit logic" in Bruno, framed by Claude.
- Not in Bruno: `WALLET_SENDER_NOT_OPEN` and a recipient who is not Open. M2 cannot freeze or close a Wallet, so nothing can reach them; the integration tests cover them.
- Correction (Claude, during the build): the session listed `WALLET_RECIPIENT_CANNOT_RECEIVE` as unreachable too. It is reachable: every recipient-side decline maps to it for the sender (`SenderDecline`), so A's ₹1 to a full C (S-15.2) is exactly that code. Bruno tests it.
- Who: you (scope); Claude (the case list).

**S-15.2 Balance Cap is tested in Bruno on a third Customer, C: fund C up to the cap (skipped once full), then a ₹0.01 Funding and a ₹1 A→C Transfer are both declined `WALLET_BALANCE_CAP_EXCEEDED`. Outflow and Inflow Limits are left to the integration tests.**
- Why C, not B: a full B could never receive again, so the happy path would fail on every later run. Being full is a stable state, so C's checks rerun forever. C is also the stranger for "a third Customer can't read A's Transfer".
- Why the A→C Transfer reaches the cap: Fundings don't count toward the Inflow Limit (`FundWallet`), so C's inflow window is empty.
- Why not Outflow/Inflow: tripping a 24-hour window on real time locks that Customer for a day. The reason is time, not that the rules are "too secure to test". Security-critical rules need the most tests; #37's integration tests control time with an injected `Clock`.
- Who: you (Balance Cap yes, Outflow/Inflow no); Claude (C, and the corrected reason).

**S-15.3 The trace is proved at two layers: one test per hop for the Transfer path in CI (the producer puts `traceparent` on the outbox row; the consumer continues it), and a live check in Bruno that finds the Transfer's trace in Tempo, asserts spans from both wallet-service and notification-service, and finds that `traceId`'s logs in Loki.**
- Why both: per-hop tests are fast and deterministic and catch the common break (context lost on a new thread); only a live check catches Debezium config, the collector or a missing exporter.
- Who: you ("automated is better", no experience); Claude (the two layers).
- Interview: *"How do you know tracing works across services?"* → each hop's propagation is a unit/integration test; one synthetic check against the real stack proves the wiring.

**S-15.4 Success responses do not carry a `traceId`. The live check finds the Transfer's trace in Tempo by a span attribute, `flowpay.transfer.id`, which wallet-service adds when it handles a Transfer.**
- Why: a Customer has no use for a trace ID on a success, and the `transferId` already identifies what happened. Rule: errors carry a `traceId` (support's only handle; ADR-0012), successes carry a business ID.
- Rejected: a W3C `traceresponse` header on every response, which exposes internals for a test's convenience.
- Cost: a small code change (the span attribute). Business IDs go on traces and logs, never on metric labels: each new label value is a new time series.
- Who: you (Tempo by `transferId`, no `traceId` to Customers); Claude (attribute name, the metrics caveat).

**S-15.5 Bruno mechanics (Claude's call; the user delegated tooling): the Money folder has one subfolder per Customer (A, B, C), each with its own OAuth2 config and `credentials_id`, and `prompt=login` so Keycloak never reuses the last session. B's Handle passes to A in a variable. Tests assert status codes, statuses and changes relative to a value captured just before, never absolute totals, so the folder reruns until A reaches the Outflow Limit.**
- Who: Claude.

## S-16. M3 Stripe Funding design (pay-in)

From the M3 design session (2026-11-19). Saga engine recorded as ADR-0013 (draft, `m3/adr-temporal`). Built as issues #49–#56, milestone M3, stacked like M2 (S-16.19). Supersedes S-10.1's "M3 = Pots" and resolves two S-9 items. Guiding rule for the whole milestone, S-16.18: scope by engineering signal, not banking completeness.

**S-16.1 M3 is Stripe pay-in only: cards, one-off payments. Pots are shelved; pay-out, bank debit and saved cards come later.**
- Why: a top-up is a full end-to-end slice on its own (API → saga → Stripe → webhook → ledger → Activity). Pay-out needs Stripe Connect, a reserve-first saga and fraud holds: a milestone of its own. Bank debit is not realistic yet. Saved cards add the Customer/SetupIntent lifecycle but no new pattern.
- Rejected: Pots in M3 (S-10.1); pay-in and pay-out together ("a lot of hassle; build incrementally").
- Who: you.
- Interview: *"Why only top-ups?"* → pay-in already shows the hard parts (saga, webhooks, idempotency); pay-out adds a different saga (reserve first, then send), left out on purpose.
- Amended 2026-12-28: pay-out is no longer "later" but out of scope (S-28.2).

**S-16.2 A new payment-service owns everything Stripe. It is ADR-0001's anti-corruption layer: no Stripe type or id leaks into wallet-service, which only ever sees a top-up id and an amount.**
- Why: Stripe is an external rail with its own model, failures and vocabulary; wallet-service stays the single owner of money (ADR-0001). Funding is still caused through `FundWallet`, the operation the dev trigger uses.
- Who: you.

**S-16.3 The top-up is a saga, orchestrated with Temporal (ADR-0013).**
- Why: a top-up spans our database, wallet-service and Stripe, waits minutes for a human and days for refunds, and must survive crashes mid-way. Without an engine the waiting, timers and retries are hand-built (state tables, schedulers, outbox-driven steps). Temporal makes them durable code. Workflow code is deterministic by design here: all I/O is in activities.
- Rejected: choreography over Kafka with a state table per step (logic spread across handlers; timeouts hand-built); a hand-rolled orchestrator.
- Cost: a Temporal server in the stack; replay rules (no `Clock`, `UUID.randomUUID` or I/O in workflow code: `Workflow.currentTimeMillis`, `Workflow.randomUUID`); `Workflow.getVersion` on every change to in-flight workflow code; activities run at least once, so each is idempotent.
- Who: you.
- Interview: *"Why Temporal over choreography?"* → the flow has timers and long waits; Temporal turns them into code you can read top to bottom, and the state survives crashes.

**S-16.4 Card data never touches FlowPay. The backend creates the PaymentIntent and sets the amount; only its `client_secret` goes to the browser, and only to the owning Customer. Stripe's Payment Element (iframes) sends the card straight to Stripe. FlowPay sees only `pi_`, `pm_`, `cus_` ids: PCI SAQ A scope.**
- A decline leaves the PaymentIntent open (`requires_payment_method`) for another card; the workflow ends only on success, our cancel, or the timeout. Only a verified webhook or our own re-fetch of the PaymentIntent ever moves money; the browser's "success" never does.
- Amounts go to Stripe in the smallest unit (paise).
- Who: agreed (Claude taught; you chose one-off cards).

**S-16.5 The top-up flow.**
1. `POST /v1/top-ups {amount}` (with `Idempotency-Key`; currency comes from the Wallet). payment-service starts a workflow whose id is the new top-up id.
2. Activity **Open Funding** (on wallet-service's worker): Wallet provisioned, OPEN, amount within the per-top-up maximum, Funding Limit and Balance Cap → insert a PENDING Funding keyed by the top-up id, one transaction. A refusal ends the top-up before any card is charged.
3. Activity: create the PaymentIntent (Stripe idempotency key from the top-up id, `metadata.top_up_id`, 3-D Secure required) → return the `client_secret`.
4. The workflow waits for a signal from the webhook, or the 5-minute timer (S-16.9).
5. On `payment_intent.succeeded`: activity **FundWallet** (wallet-service), idempotent on the top-up id, completes the PENDING Funding with one Journal Entry: Funding Clearing − / Main Balance +.
6. Infrastructure failures retry (and alert); a business Declined from FundWallet (the Wallet froze, the Balance Cap filled meanwhile) compensates with a Stripe refund (S-16.14).
- Open, for the issue design: Update-With-Start (the request waits for the workflow to hand back the `client_secret`) vs creating the PaymentIntent in the request handler before starting the workflow.
- Who: you (the flow); agreed (details).

**S-16.6 Open Funding is a synchronous check plus a PENDING insert, and it fails closed: if wallet-service is down, no top-up starts. wallet-service runs its own Temporal worker on its own task queue for Open Funding and FundWallet; the activity interfaces are a shared contract in `libs/`.**
- Why sync and fail closed: the Balance Cap depends on live ledger state, so a local copy can't check it; and if wallet-service is down we couldn't credit the money anyway, so charging the card would only create a refund. The check is advisory: FundWallet under the ledger locks stays the authority (ADR-0006), and the Declined → refund path stays.
- Why a worker in wallet-service: the workflow calls wallet-service like any activity, with Temporal's retries, timeouts and history, and no HTTP client, auth or retry code between the services.
- Rejected: a local read model of Wallet fields fed by CDC (the user's first idea; can't see the Balance Cap); payment-service activities calling wallet-service over HTTP or gRPC.
- Resolves S-9's "a Declined Funding with real money already taken": pre-check first, refund on a later decline.
- Who: you (sync, fail closed, worker); Claude (the advisory-only point).

**S-16.7 Funding statuses are ledger facts only: PENDING → COMPLETED | DECLINED | CANCELLED, each transition a guarded update (`WHERE status = 'PENDING'`). Payment and refund states (paid, refunded, refund failed) belong to payment-service's Top-up, shown by `GET /v1/top-ups/{id}`. Activity shows PENDING Fundings at once, sorted by creation time; CANCELLED ones are hidden unless asked for (`GET /v1/wallets/me/activity?include=cancelled`).**
- Why the PENDING row: the Customer sees their top-up immediately rather than wondering where it went (the user: "not putting it in creates anxiety").
- Why statuses split across services: a Funding says what happened in the ledger; whether a card was refunded is Stripe's story, owned by the anti-corruption layer.
- A new migration (V3 is merged; no more in-place edits).
- Who: you (PENDING row, hidden-by-default cancelled); Claude (split of statuses, the parameter name).

**S-16.8 Retry infrastructure failures; compensate only on a business result. Timeouts, 5xx and a down service are retried with backoff (and alerted when they persist); only a business Declined triggers a refund.**
- Why: refunding because wallet-service was briefly down would turn an outage into lost revenue and a confused Customer; the money is safe in Funding Clearing's counterpart (Stripe) while we retry.
- Who: agreed (Claude taught).

**S-16.9 The workflow waits 5 minutes for payment. On timeout it first re-fetches the PaymentIntent: succeeded → fund; otherwise cancel the PaymentIntent, then the Funding.**
- Why re-fetch: the same check covers a lost or late webhook. Why the order is safe: Stripe refuses to cancel a PaymentIntent that has succeeded, so "paid" and "cancelled" can't both happen.
- Who: you (5 minutes); agreed (re-fetch first).

**S-16.10 The webhook is `POST /webhooks/stripe` in payment-service. The path is public: its only authentication is Stripe's signature (`Webhook.constructEvent` over the raw body, endpoint secret, timestamp tolerance). Then a consistency check against our data: the Top-up exists, its `pi_` and amount/currency match.**
- Thin handler: verify, signal the workflow, return 200 fast. A 5xx only when we failed (Temporal down): Stripe then retries with backoff for 3 days, which is our retry. Ignored or unknown events get 200, or Stripe would retry them for 3 days.
- Why fast even though we're idempotent: idempotency makes duplicates safe; a slow handler makes more of them, and an endpoint that keeps failing is disabled by Stripe.
- Local development: `stripe listen --forward-to`.
- Who: you (payment-service, signature, thin handler); Claude (5xx vs 200 rule, raw body).

**S-16.11 No deduplication gate. Duplicates are harmless downstream: the workflow's signal handler ignores a second outcome, and FundWallet is idempotent on the top-up id. Received events go to a Postgres log (`evt_` id as primary key, type, `pi_`, received at), written after a successful signal with `ON CONFLICT DO NOTHING`: an audit trail, not a gate.**
- Rejected: Redis with a 3-day TTL (the user's idea). Events can be resent by hand at any time, so the 3-day premise is false; and a gate can't be correct: mark-then-signal loses the event when the signal fails, signal-then-mark lets a duplicate through after a crash. Only downstream idempotency gives exactly-once effects, and it was already there.
- Who: agreed (you: Postgres log; Claude: no gate).
- Interview: *"How do you deduplicate webhooks?"* → we don't gate on it; every effect is idempotent, and the log is for audit.

**S-16.12 Routing: the PaymentIntent carries `metadata.top_up_id`, which is the workflow id, so PaymentIntent events signal directly. Refund and Dispute events carry no metadata: they're resolved by `pi_` on the Top-up row (unique index). A signal to a closed workflow → read the Top-up: same outcome → 200; contradicts our state → 200 + alert; no `top_up_id` → log, 200.**
- Who: you (lookup by `pi_`); Claude (metadata routing, late-event rules).

**S-16.13 Subscribed events: `payment_intent.succeeded`, `payment_intent.canceled`, `refund.updated`, `refund.failed`, `charge.dispute.created`, `charge.dispute.closed`.**
- Not `payment_intent.payment_failed`: the PaymentIntent stays open and Stripe.js shows the decline. Not `charge.*` (twins of the PaymentIntent events). Not `refund.created` (we just made it). Not `charge.dispute.funds_*` (repeat created/closed).
- `payment_intent.canceled` also catches a cancel made by hand in the Dashboard.
- Who: you (the groups); Claude (narrowed within them).

**S-16.14 A refund is issued by the top-up workflow, which waits for its final state (`refund.updated` / `refund.failed`), with a timer that re-fetches the Refund from Stripe; still pending → keep waiting and alert. Refunds use an idempotency key from the top-up id. The Top-up ends REFUNDED or REFUND_FAILED (alert a human).**
- Why wait (the user: "let's not assume anything related to money; a little cost is bearable for accuracy"): a waiting workflow costs nothing, and a refund can fail days later (closed card).
- Cost: workflows live for days, across deployments, so `Workflow.getVersion` discipline is real, not theoretical.
- Rejected: ending after issuing the refund and treating `refund.failed` as an alert-only late event.
- Who: you.

**S-16.15 Disputes, minimum: one Dispute workflow per Stripe dispute (workflow id = `dp_…`), started with Signal-With-Start by both `created` and `closed`. It records the Dispute (payment-service), moves up to the disputed amount into a per-Wallet **Disputed** Customer Ledger Account (a hold, via a wallet-service activity), alerts a human, and waits for `closed`: won → release the hold; lost → the hold goes to Funding Clearing, any shortfall handled by hand. ~~3-D Secure is required on every top-up.~~ (3DS part superseded by S-26.1: `automatic`.)**
- Why a workflow: two services must both act, with retries, and the outcome comes weeks later. Why Signal-With-Start: order-proof (`closed` first still works) and duplicate-proof.
- Why 3DS: most fraud disputes on authenticated payments shift liability to the card's bank.
- Deferred, design known: block outflows while in debt; inflows repay the debt first; Dispute Receivable and Dispute Losses System Ledger Accounts; write-off; a dispute-fee account. Deferred because it's finance depth with no new engineering pattern (S-16.18).
- Who: you (minimum; Disputed account); Claude (workflow id, Signal-With-Start).
- Interview: *"What happens on a chargeback?"* → explain the minimum, then the deferred design and why it was deferred.

**S-16.16 Top-up limits: minimum ₹100, checked by payment-service on the request; maximum ₹50,000 per top-up, a new `limit_tier.funding_maximum` (= `transfer_maximum`); and S-13.2's Funding Limit, `limit_tier.funding_limit` ₹1,00,000 over the tier's `limit_window`, code `WALLET_FUNDING_LIMIT_EXCEEDED`. Both limits are enforced by Open Funding with the Balance Cap.**
- Why ₹100: clears Stripe's minimum charge after conversion to the account's settlement currency; fees eat tiny top-ups; it blunts card testing (fraudsters probe stolen cards with tiny charges). It's the provider's rule, so payment-service checks it.
- Why the per-top-up maximum: bounds what one stolen card loads in one charge. Limits live per tier in wallet-service, so KYC tiers can raise it later.
- Why the Funding Limit stays: decided in S-13.2 by you. Claude first proposed dropping it (Balance Cap + Outflow Limit already bound the stolen-card loop) without having S-13.2 in front of it; corrected while writing this log, ~~pending your confirmation~~ confirmed (you, 2026-11-23; in practice already by S-18.1, where you designed its reservation, and built in #50).
- Open, for the issue design: whether PENDING Fundings count towards the Funding Limit (they should, or parallel top-ups slip past it) and the lock that makes that count safe.
- Who: Claude (you delegated the numbers); you (Funding Limit, S-13.2).

**S-16.17 Reconciliation, light: a daily Temporal Schedule pulls the previous day's Stripe balance transactions, matches each to a Top-up by `pi_`, compares amounts, lists mismatches in both directions and alerts. Report only; nothing is fixed automatically.**
- Why: the safety net that proves the webhook, timeout and idempotency design worked; catches anything the live paths missed.
- Who: you.

**S-16.18 Scope rule: FlowPay is a resume project, not a bank. Where a feature's remaining depth is domain knowledge without new engineering patterns, build the minimum and record the full design as deferred.**
- Why: the engineering signal is in the saga, idempotency, concurrency and integration; chargeback accounting adds banking rules on the same patterns. Being able to explain a deferred design and why it waits shows judgment.
- Who: you.

**S-16.19 M3 is eight stacked end-to-end slices: Temporal + payment-service skeleton (#49) → PENDING-first Funding in wallet-service (#50) → top-up happy path (#51) → webhook + timeout (#52) → refund on decline (#53) → disputes, minimum (#54) → daily reconciliation (#55) → end to end in Stripe test mode (#56). Each issue gets its own design discussion before it's built; M3 merges whole, like M1 and M2.**
- Why this order: each slice is usable on top of the previous one; wallet-service's side lands before anything calls it; compensation, disputes and reconciliation all need the webhook path first.
- Testing without a frontend: Bruno confirms PaymentIntents with Stripe's test payment methods; a tiny static page with the Payment Element covers a manual 3-D Secure check.
- Who: Claude (the split); you (accepted).

## S-17. Temporal and payment-service skeleton (#49)

**S-17.1 Temporal's state lives in our Postgres container, in its own `temporal` and `temporal_visibility` databases owned by a `temporal` role. Temporal's schema tool creates them in a one-shot compose job, like the `migrate-*` jobs. The Temporal UI runs next to the server.**
- Rejected: a second Postgres container (one more moving part for nothing); the single-binary dev server on SQLite (fine for a demo, but nothing like production, and the history tables can't be shown).
- Who: you (own database in our container); Claude (Postgres over SQLite).

**S-17.2 The Temporal Spring Boot starter wires the workers in both services (config in `application.yaml`, workflows and activities as beans).**
- Rejected: building `WorkerFactory` by hand (boilerplate the starter already owns).
- Who: Claude (tooling).

**S-17.3 `libs:contracts` is split by kind: the existing Kafka payloads move to `contracts.events.{kyc,wallet}`; the activity contract wallet-service implements goes in `contracts.activities.wallet` (the interface, its input and output records, the task queue name). The Temporal SDK is a `compileOnly` dependency of `libs:contracts`.**
- Why the move is safe: events route by the explicit `TYPE` strings (`flowpay.wallet.FundingCompleted`), never by class name.
- Why `activities`, not `temporal`: `events` names a concept, not Kafka; `activities` keeps the symmetry.
- Why `compileOnly`: the interface needs Temporal's annotations, but notification-service consumes events only and must not get Temporal on its classpath; the JVM ignores annotations whose classes are absent at runtime, and the two Temporal services bring their own SDK.
- Rejected: a separate `libs:` module for activities (a whole module for one interface); mixing activities and events in one package (your call: messy).
- Who: you (contracts module, `events` subpackage); Claude (`activities` name, `compileOnly`).

**S-17.4 Activity versioning rules: every activity method pins its type name with `@ActivityMethod(name = "...")`; its records only gain optional fields, never lose or re-type one; a behaviour change is a new activity (`OpenFundingV2`), not an edited one.**
- Why: Temporal identifies an activity by its type name (by default the method name) and stores its arguments as JSON in workflow history; a running workflow replays against both. Pinning the name is the same idea as the events' `TYPE` constants.
- Who: Claude.
- Interview: *"How do you evolve a Temporal contract without breaking running workflows?"*

**S-17.5 wallet-service's activity implementation is an inbound adapter in `funding/api`, next to the controllers and Kafka listeners. It maps the input to a use-case command, calls the use case and maps the result back; no business rule lives in it. Idempotency on the top-up id lives in the use case. Business outcomes (Declined) return as values; infrastructure failures throw, and Temporal retries them. The class is named for what it does (e.g. `FundingActivitiesAdapter`), because `wallet/activity` is already the account activity feed.**
- Rejected: a new `temporal` package (your first idea): `api` already means "every inbound adapter" in this codebase (`KycEventListener` sits in `wallet/api`).
- Who: you (inbound adapter); Claude (`api`, per the existing convention).

**S-17.6 The trust boundary has three layers: (1) network, the Temporal frontend is only on the internal compose network, its ports published to `127.0.0.1` for the UI and CLI; (2) wallet-service's own state checks, the amount is fixed when the Funding is opened, `FundWallet` only completes a PENDING Funding, everything is idempotent; (3) deferred: mTLS between workers and server, and Temporal's Authorizer/ClaimMapper for per-namespace authorization.**
- Why not state checks alone (your first answer): a caller who can reach port 7233 can call Open Funding and then `FundWallet`, and both checks pass because the caller created the state. State checks guard against our own bugs and duplicates, not a forged caller.
- Why mTLS waits: production hardening with no new pattern in the local stack (S-16.18); explaining it is the interview value.
- Who: you (state checks); Claude (network layer, deferred mTLS).
- Interview: *"Your services talk through Temporal instead of HTTP, so where did Keycloak go?"*

**S-17.7 payment-service has no outbox, no Debezium role and no Kafka dependency in M3. The init script makes the `_debezium` role optional per service.**
- Why: nothing consumes payment-service facts in M3. Correction to the reasoning (you: "every workflow ends in wallet-service"): REFUNDED, REFUND_FAILED and dispute outcomes are payment-service-only facts; they just have no consumer yet. An outbox later is one migration and one role.
- Who: you.

**S-17.8 The cross-service smoke test is test-only, contract-test style: payment-service's test runs the smoke workflow in Temporal's test environment with a fake implementation of the wallet activity interface on wallet's task queue (proves the call, its arguments and its queue); wallet-service's test runs the real adapter and use case against Testcontainers Postgres (proves the implementation honours the contract). No `ping` activity or health workflow ships in production. The compose check "both workers connect and poll their queues" moves from #49 to #51, the first slice with real registrations.**
- Why: a Temporal Java worker with nothing registered doesn't poll, and in #49 neither service has real workflows or activities yet.
- Gap: both sides compile against one interface, so only a real run catches serialization drift; that's #56.
- Rejected: a production `ping` activity and health workflow (code that exists only to be pinged).
- Who: Claude (test design); you (test-only).

## S-18. Funding becomes PENDING-first (#50)

**S-18.1 Funding Limit check is a reservation: Open Funding, under a lock, sums the Wallet's PENDING and COMPLETED Fundings whose `created_at` is in the Limit Window and refuses if that plus the new amount goes over the Funding Limit. The PENDING row is the reservation; DECLINED or CANCELLED releases it by dropping out of the sum.**
- Why PENDING counts: Open Funding posts nothing, so counting only COMPLETED lets parallel top-ups each see the same unused headroom (5 × ₹50,000 against ₹1,00,000).
- Why the row is the reservation: a separate `reserved` counter is a second copy of what the rows already hold; every transition must update both, and a missed release drifts silently. Derived from the rows, it can't drift.
- Why `created_at`: the reservation is made when the row is created; counting by completion time would move a Funding in or out of the window when Stripe confirms.
- Open: which lock serialises concurrent Open Fundings (S-18.2); whether the reservation also holds Balance Cap headroom.
- Who: you (reservation); Claude (row as reservation, `created_at`); you agreed.
- Interview: *"Two top-ups arrive at once, each under the limit, together over it. What stops them?"*

**S-18.2 Open Funding locks only the Wallet's Main Balance Ledger Account (`FOR UPDATE`, through `Ledger.lock`), then, in this order: returns the existing Funding if one has this top-up id; reads the Wallet's status; sums the Fundings in the window; inserts the PENDING row; commits. Funding Clearing is not locked. Cancel Funding and FundWallet's decline take no Main Balance lock for the limit; their `WHERE status = 'PENDING'` guard is enough.**
- Why Main Balance: it already exists for every provisioned Wallet, is per Wallet, and is the row Transfers, Pot moves and FundWallet already lock, so a freeze or completion can't slip between the check and the insert.
- Why one lock can't deadlock: a transaction holding a single lock can't be part of a cycle. FundWallet still takes Clearing and Main Balance together in `Ledger.lock`'s order.
- Why not Clearing: it is shared by every Wallet, so locking it would serialise every Customer's top-ups; Open Funding changes no balance.
- Why the others need no lock: leaving PENDING never grows the sum (COMPLETED stays in, DECLINED/CANCELLED drop out). A racing Open Funding can at worst see a reservation that is about to be released and decline conservatively, never over-admit.
- Why the order: the sum must be a statement after the lock wait. Under READ COMMITTED (the default for writes here) each statement sees what committed before it, so it includes the row the previous holder inserted. Under REPEATABLE READ the snapshot would be stale. The idempotency check goes first, or a retry would count its own reservation and decline itself.
- Cost: Open Funding briefly blocks Transfers and Pot moves on that Wallet; the transaction is DB-only (no Stripe call), so it is milliseconds.
- Amended by S-18.3: the Balance Cap check needs what the Wallet holds, which `LockedLedgerAccounts.heldBy` only gives after `Ledger.lockWithWholeWallet`. So Open Funding locks the whole Wallet (all its Customer Ledger Accounts, Main Balance among them), not Main Balance alone. Everything above still holds: still per Wallet, still no Clearing, and FundWallet and a Transfer's recipient side already lock the whole Wallet the same way.
- Who: you (Main Balance, no Clearing); Claude (order, why the other transitions need no lock).
- Interview: *"Your lock protects a check, but the check reads rows nobody updates. Why does it work?"*

**S-18.3 PENDING Fundings also reserve Balance Cap headroom. Open Funding refuses if held + PENDING + amount goes over the cap; an incoming Transfer's recipient check becomes held + PENDING Fundings + amount ≤ cap. For the cap, PENDING is counted with no window and COMPLETED is not counted (it is already in what the Wallet holds).**
- Why reserve (you): a Stripe charge is costlier to undo than a Transfer is to refuse. Declining at FundWallet means the card was charged and must be refunded; declining a Transfer costs the sender a retry.
- Why it is race-free: Open Funding and a Transfer's recipient side both lock the recipient Wallet whole, so each sees the other's committed result.
- Rejected: FundWallet re-checks the cap and declines (a charged card, then a refund); no cap reservation (the cap is broken at completion).
- Cost: a Transfer can be declined for money that never arrives, if the top-up later fails. The sender is told only the shown reason, never the recipient's. And every PENDING Funding must end; a stuck one holds headroom until the saga cancels it.
- Who: you.
- Interview: *"Why can a pending top-up make someone else's transfer fail?"*

**S-18.4 FundWallet, in order: lock the Funding row (`FOR UPDATE`) by top-up id; if it is not PENDING, return its stored outcome (COMPLETED → completed; DECLINED → declined with its code; CANCELLED → ~~declined~~ a non-retryable `FundingCancelled` failure, amended 2026-11-20, I-20.17); lock the Wallet whole plus Funding Clearing; re-check the Wallet's status; post and mark COMPLETED, or mark DECLINED (`WALLET_NOT_OPEN`, the code `funding` already has; corrected from `WALLET_FROZEN`/`WALLET_CLOSED`, which Claude named before checking the schema). The tier's limits are not re-checked. Wallet-service never refunds: it returns DECLINED and payment-service's saga runs the refund.**
- Why the Funding row lock (you): Cancel Funding's `UPDATE … WHERE status = 'PENDING'` waits behind it, so FundWallet never posts and then finds the Funding cancelled; a duplicate FundWallet waits, sees COMPLETED, and leaves the ledger alone.
- Lock order, everywhere: Funding row, then Ledger Accounts. Cancel takes only the Funding row; Open Funding takes the Wallet and inserts a new row (its idempotency read is unlocked). Nothing takes the Wallet then waits on a Funding row, so no cycle.
- Why re-check Wallet status: a freeze or close is a new fact after admission; read after the Ledger locks, as `SendTransfer` does.
- Why no tier re-check (you, after Claude's push-back; your first answer was to re-check for defense in depth): the reservations decided the limits at admission and everything since respected them. A re-check only fires on a mid-flight tier migration or an arithmetic bug, and its failure is a charged card plus a refund for money that was within the rules. Admission is where limits are decided; a lowered tier doesn't reject authorised money in flight. An arithmetic bug is caught by detecting (log/alert if over the cap after completion), not declining.
- Why the saga refunds: wallet-service can't reach Stripe and shouldn't know it exists (ADR-0013); the compensation lives in one place, the workflow.
- Contract: `FundWalletResult.declined` gains the decline code (optional field already on the record, so allowed by S-17.4).
- Who: you (Funding row lock, order, no tier check); Claude (lock order, saga owns the refund, detect not decline, contract code).
- Interview: *"The card is charged, then the wallet is frozen. What happens to the money?"*

**S-18.5 A declined Open Funding stores a DECLINED Funding row with its code, under the same lock. FundWallet, Open Funding and Cancel Funding throw a non-retryable `ApplicationFailure` (type `FundingNotFound`) when an id that should exist doesn't; the workflow refunds and alerts.**
- Why store the decline (you): the Activity list shows Declined Fundings (CONTEXT.md); and a retried Open Funding returns the stored decline instead of re-running the checks and maybe passing, so one top-up id has one answer. A new attempt is a new top-up id. DECLINED rows count towards neither sum.
- Effect on S-18.4: a FundWallet after a declined Open Funding finds DECLINED and returns it, so a missing Funding is left to a forged caller (S-17.6), data loss or misrouting: never a business case.
- Why non-retryable: Temporal's default activity retry policy retries forever; a row that will never appear makes that a spin. Third kind of result next to S-17.5's two: business outcome → value; transient failure → throw, retried; broken invariant → non-retryable failure.
- Who: you (store the decline, non-retryable); Claude (the three kinds).
- Interview: *"Which activity failures should Temporal retry, and which not?"*

**S-18.6 The dev Funding trigger (`POST /v1/dev/wallets/me/fundings`) is deleted in #50.**
- Why (you): it was a test aid for M2, when Funding had no real source. After #50 `FundWallet` means "complete a PENDING Funding", so the endpoint maps to no use case; keeping it would mean a second, dev-only way money enters a Wallet that skips the PENDING step the real path takes.
- Rejected: an Open + Fund in one dev call with a made-up top-up id (a code path production never runs, kept alive only for Bruno).
- Cost: until the top-up flow and Stripe test mode work end to end (#56), Bruno's money flows (`2-c-signs-up-and-fills-up/03`, `/04`, `3-a-sends/01`) have no way to put money in; they move to the top-up path when it exists. Acceptance tests (`DevFundingAcceptanceTest`, `WalletAcceptanceTest`) fund through the Open Funding and FundWallet use cases directly.
- Who: you (delete); Claude (what replaces it in tests and Bruno).

**S-18.7 M2's Funding rows are wiped, not migrated: drop the local Postgres volume and recreate. The schema change is still a new `V4`, not an edit to `V3`.**
- Why wipe (you): a dev project with no production data; no row is worth a backfill.
- Why still V4 (Claude): an applied migration is immutable; Flyway checksums it, and editing V3 breaks every database that already ran it. Wiping removes the data, not the rule. What the wipe buys is a V4 with no backfill: new NOT NULL columns need no default and no faked values for old rows.
- Who: you (wipe); Claude (V4, not an edited V3).

**S-18.8 A Funding's id is the top-up id: `funding.id` is supplied by payment-service, not generated by Wallet. No separate `top_up_id` column. The primary key is the idempotency key: a retried Open Funding finds the row by id.**
- Why Wallet holds the id at all (Claude): Open Funding can commit and then crash before reporting; Temporal re-runs it. Only a unique key in Wallet's own table, checked in the same transaction as the insert, stops a second PENDING row reserving the limit twice. It plays the role `Idempotency-Key` plays for HTTP; it's not a link to payment data. The Top-up row and its Stripe ids stay in payment-service.
- Why the id itself (you): is there a Funding that doesn't come from a top-up? Not on the roadmap. And the answer holds even if one appears: every outside money source enters through payment-service, the anti-corruption layer (ADR-0001), which mints a UUID for its own operation (a bank pay-in, a payment-link payment) the way it does for a Top-up. So "the Funding's id is the id of the payment-service operation that caused it" stays true. Bonus: one id for a Customer or support to quote across both services.
- Rejected: a `top_up_id UNIQUE NOT NULL` column next to a Wallet-generated id (a second unique index and two ids for one thing, guarding against a source that would still arrive with a UUID).
- Obligations: payment-service mints top-up ids as uuidv7 (I-2), so `funding`'s primary key and `ix_funding_wallet` keep time-ordered inserts; V4 drops `funding.id`'s `DEFAULT uuidv7()`. Would break only if a source's id came from outside without payment-service wrapping it, which ADR-0001 forbids.
- Who: you (the id is the top-up id); Claude (why Wallet must hold the key, the ACL argument, uuidv7 obligation).
- Interview: *"An activity commits, then the worker dies before reporting. What stops the retry from doing it twice?"*

**S-18.9 Cancel Funding (new activity, `CancelFunding` v1, keyed by the top-up id): lock the Funding row `FOR UPDATE`; if PENDING, set CANCELLED; return the row's status either way (`CANCELLED`, `COMPLETED` or `DECLINED`). No Wallet lock, no refund.**
- Why row lock only (you): cancelling posts nothing; CANCELLED drops out of both sums (S-18.1, S-18.3), so the reservation is released by the status change. Fits S-18.2 and S-18.4's lock order.
- Why return the status instead of "do nothing" silently (you, after Claude's push-back): the workflow chooses its next step from the answer. Same shape as S-18.4, where FundWallet returns the stored outcome for a finished Funding.
- What the workflow does: `CANCELLED` → the Top-up ends cancelled. `COMPLETED` → can't happen if S-18.10 holds (only FundWallet completes, only after Stripe says succeeded); it means money in a Wallet with no charge behind it: log and alert, no automatic action. `DECLINED` → the Funding already ended; nothing to do.
- Why no refund (you): no money moved. CANCELLED is the compensation for Open Funding's reservation, not a refund.
- Who: you (row lock, cancel only PENDING, return the status, no refund); Claude (return the state, not nothing; what the workflow does with COMPLETED).

**S-18.10 On the workflow's timeout, Stripe decides the outcome, not the timer. The workflow calls Stripe's cancel on the PaymentIntent first and acts on Stripe's answer; Wallet cancels only after Stripe confirms. Stripe is the source of truth for whether the card was charged.** (Workflow side: lands with the workflow issue, not #50.)
- The race (Claude): the timer fires at the moment 3-D Secure completes and the payment succeeds, with the webhook still in flight. Cancel the Funding first → Stripe refuses the cancel → the card is charged and the Funding is CANCELLED, so a refund is needed. Stripe first → its answer is final, nothing to reconcile.
- Act on the API response, don't wait for a webhook (Claude, correcting your "wait for the cancellation webhook"): Stripe's cancel answers synchronously. `canceled` → Cancel Funding. A refusal carries the PaymentIntent's real status: `succeeded` → FundWallet (money is real); `processing` → wait for the outcome (webhook, or retrieve the PaymentIntent), then branch. A webhook that arrives afterwards is a duplicate and is ignored. A `payment_intent.canceled` webhook before the timer is the same confirmation: Cancel Funding, no Stripe call.
- You: when unsure, ask Stripe (retrieve the PaymentIntent) rather than trust the absence of a webhook. Webhooks are notifications; the API is the truth.
- Stripe down (you asked about backoff): the Stripe call is an activity under Temporal's retry policy, which is exponential backoff (start 1 s, ×2, capped at 1 min), unlimited attempts, alert when it has been failing for an hour. Network and 5xx errors retry; Stripe's "wrong state" refusal is an answer, not an error. While unresolved the Funding stays PENDING and keeps its reservation: when we don't know whether money moved, we hold the headroom.
- Nuance (Claude): Stripe is the truth for the card; Wallet stays the truth for Wallet money (ADR-0001). The Funding's status doesn't mirror Stripe 1:1: a charged card with a frozen Wallet is Stripe `succeeded` + Funding DECLINED + a refund (S-18.4).
- `payment_intent.payment_failed` is not final in Stripe (the PaymentIntent returns to `requires_payment_method`; the customer may retry): open for the workflow design.
- Who: you (timeout, Stripe as source of truth, retrieve the status, backoff); Claude (the race, Stripe-first order, sync answer instead of webhook, retry policy numbers, hold while unknown).
- Interview: *"Your timeout fires just as the payment succeeds. Walk me through what happens."*

**S-18.11 Read side. Activity shows a PENDING Funding at its `created_at`, and it keeps that place when it settles. CANCELLED Fundings are hidden unless `?include=cancelled`; DECLINED ones stay visible by default. `GET /v1/fundings/{id}` is for the Wallet's owner only; anyone else gets 404.**
- Why `created_at` (you): it's when the Customer started the Top-up. Claude: it's also the only choice keyset pagination survives (S-14.3, order `(occurred_at DESC, id DESC)`). Sorting by settle time would move a row above a cursor the client already holds, so infinite scroll would skip it or show it twice. A row's sort key must never change; its status may.
- Why hide CANCELLED (you): an abandoned checkout is noise in a money history, and no money moved. DECLINED stays: a charged-then-refunded or refused Top-up is something the Customer must see (CONTEXT.md).
- Why 404, not 403 (you): a 403 confirms the id exists, which lets a caller probe for other Customers' Fundings. Not found and not yours look the same.
- Note: the total order across both tables (S-14.3) now leans on payment-service's uuidv7 top-up ids (S-18.8) being unique next to Wallet's Transfer ids; with 74 random bits per millisecond, a collision isn't a realistic concern.
- Who: you (all three); Claude (keyset reason, 404 reason).
- Interview: *"Why can't a pending item move when it settles in an infinitely scrolled list?"*

## S-19. Top-up happy path (#51)

**S-19.1 `POST /v1/top-ups` starts the workflow with Update-With-Start (`USE_EXISTING`): one atomic call starts the workflow if it isn't running and sends it an Update, whose handler waits (`Workflow.await`) until the workflow has the `client_secret` or a refusal. The handler waits a bounded time (10 s): 201 with the Top-up and its `client_secret`; 422 when refused; 202 with the top-up id on timeout, and the client polls `GET /v1/top-ups/{id}`. Resolves S-16.5's open choice.**
- Why an Update (Claude taught): a Signal returns nothing; a Query answers at once and can't wait, so start-then-query is a polling loop with a guessed interval. An Update is "tell me when it's ready", recorded in history.
- Why with-start: start and Update separately is two round trips with a crash window between them; together, a retry attaches to the existing workflow.
- Why not the PaymentIntent in the handler (you): every step stays in workflow history; a crash between "PaymentIntent created" and "workflow started" can't orphan a PaymentIntent; Open Funding before the PaymentIntent is plain sequential code.
- Cost: the HTTP thread waits on two hops (wallet-service, Stripe), hence the bound and the 202.
- Who: you (Update-With-Start, 202 + poll); Claude (the message kinds, the bound).
- Interview: *"Your request has to start a long workflow and return something it computes. How?"*

**S-19.2 Deduplication is the Top-up row, not `@Idempotent`: the handler first inserts the row (backend-generated uuidv7 id, `customer_id`, `idempotency_key`, amount, CREATED) in its own short transaction, unique on `(customer_id, idempotency_key)`. A conflict loads the existing row: a different amount → 422 `IDEMPOTENCY_KEY_REUSED` (the code `@Idempotent` uses); a final state → answer from the row without calling Temporal; otherwise Update-With-Start with workflow id = the row's id.**
- Why not `@Idempotent` (Claude found): it stores 2xx and 4xx alike, so a first 202 would be replayed forever and a retry never gets the `client_secret`; and it holds a DB transaction and the key's row lock open while the method runs, now up to 10 s on wallet-service and Stripe.
- Why not a workflow id derived from the key (you considered, with an Update validator for a changed body): Temporal forgets a closed workflow after retention, so a late retry with the same key would start a fresh workflow and charge again. The row in Postgres has no retention, holds the amount to compare, and then makes the validator redundant (you: "might as well just deduplicate by this").
- Why a final state skips Temporal (Claude): after retention, `USE_EXISTING` finds nothing and would start a new workflow with the same id: a second PaymentIntent. Temporal's reuse policies can't help once it has forgotten the id.
- Why unique insert, not lookup-then-insert: two concurrent requests can both look and miss; only one wins the insert.
- Who: you (row-first dedup, drop the validator); Claude (the two `@Idempotent` problems, the retention trap).
- Interview: *"How do you make 'start a workflow' idempotent for an HTTP client's key?"*

**S-19.3 A CREATED row with no workflow (the process died between the insert and the start, and the client never retried) is left as it is. Documented, not swept.**
- Why (you): it's invisible and harmless. No Funding exists (Activity doesn't show it), the client never got the id, there's no list endpoint, and nothing was reserved or charged. A late retry starts the workflow and the top-up proceeds.
- Rejected: #52's timeout (a workflow timer; an orphan has no workflow); a sweeper Schedule (code for a case no one sees).
- Revisit when: a list-my-top-ups endpoint makes orphans visible.
- Who: you (leave it); Claude (why #52's timer can't reach it, who can see an orphan).

**S-19.4 Top-up states: CREATED → REFUSED | AWAITING_PAYMENT; AWAITING_PAYMENT → PAID | CANCELLED (#52); PAID → FUNDED | REFUNDING (#53); REFUNDING → REFUNDED | REFUND_FAILED (#53). Final: REFUSED, FUNDED, CANCELLED, REFUNDED, REFUND_FAILED. #51 builds CREATED, REFUSED, AWAITING_PAYMENT, PAID, FUNDED; each later issue adds its own. Transitions are an enum (each state lists where it may go) plus a guarded update (`WHERE state = :from`).**
- Why REFUSED, not DECLINED (you, after Claude's push-back): in card payments "declined" means the issuer declined the card, which in our design leaves the Top-up alive in AWAITING_PAYMENT. Cost (you): the API is less homogeneous than Transfer and Funding's DECLINED; the glossary defines Refused (Top-up).
- Why REFUSED ≠ CANCELLED (Claude): refused = our rules said no, no PaymentIntent, a DECLINED Funding; cancelled = the Customer never paid, the PaymentIntent cancelled at Stripe, the PENDING Funding released.
- Why PAID and FUNDED are separate: between Stripe's "paid" and FundWallet there's a window (seconds, or longer while wallet-service is retried) where the card is charged and the Wallet isn't credited.
- Why REFUNDING: a refund can take days (S-16.14); PAID during that time would look like money on its way in.
- Why no DISPUTED (Claude): Disputes have their own record and workflow (S-16.15); the same fact twice, and the Top-up would have to move back when a dispute is won.
- REFUSED stores the Open Funding decline code (`WALLET_*`), so GET and the 422 can say why.
- Why a DB lookup table was not used (Claude): only our code reads the transitions; the enum catches programming mistakes, the guard catches races and late duplicates.
- Who: you (the states, the transition table, REFUSED); Claude (the four push-backs, REFUNDING, enum + guard).
- Interview: *"Walk me through your payment states. Why is 'paid' not the same as 'funded'?"*

**S-19.5 The workflow moves the row through activities on payment-service's own worker: `TopUpActivities` (Postgres: mark refused, awaiting payment with the `pi_`, paid, funded) and `StripeActivities` (create the PaymentIntent), next to `TopUpWorkflow`. Regular activities, not local ones. Each `mark…` is a guarded update: zero rows and already in the target state → success (a retry); any other state → non-retryable failure.**
- Why activities (you): workflow code must not do I/O; it replays.
- Why Stripe and Postgres apart (Claude): a failed DB write retries without calling Stripe again (and Stripe's idempotency key returns the same PaymentIntent if it were); one job per class.
- Why not local activities (Claude): retry quirks and no separate step in the UI, to save milliseconds that don't matter here.
- Who: you (activity on payment-service's worker); Claude (split, guard semantics, regular activities).

**S-19.6 A refused top-up answers 422 with the `WALLET_*` reason and the top-up id; the row is committed as REFUSED, and a retry rebuilds the same 422 from the row.**
- Why (you): matches M2's declined Transfer (S-12.12: committed row, 422 problem).
- Who: you.

**S-19.7 In #51 the workflow waits on a `paymentSucceeded` signal carrying the `pi_`; tests send it directly. The handler ignores a `pi_` that isn't the workflow's (logged) and duplicates are harmless. No timeout until #52; a FundWallet decline after payment fails the workflow loudly (non-retryable, logged) until #53's refund.**
- Why a signal (you): "something happened outside" is what signals are for, and it's the entry #52's webhook will use, so #51's tests exercise the real path.
- Why waiting forever is acceptable here (Claude): M3 merges whole, so no build without #52's timer ships; and adding the timer needs no `Workflow.getVersion`, because no deployed history exists.
- Who: you (signal, tests signal); Claude (the `pi_` check, the interim decline behaviour, no versioning needed).

**S-19.8 The `client_secret` is never stored in Postgres: `GET /v1/top-ups/{id}` (owner only, anyone else 404) reads the state from the row and the secret by querying the workflow while it is AWAITING_PAYMENT.**
- Why (you proposed querying the workflow; Claude: not storing it): whoever holds the secret can confirm the payment; keeping it out of our database is less to protect. A closed workflow is only queryable during retention, but by then the secret is useless.
- Who: you (query); Claude (no storage, why it's safe).

**S-19.9 Stripe sits behind our own `PaymentGateway` port: a Stripe adapter (Stripe Java SDK) and a fake for workflow tests. The adapter is tested with the real SDK pointed at WireMock, asserting the request: `Idempotency-Key` from the top-up id, `metadata[top_up_id]`, 3-D Secure required (`payment_method_options[card][request_three_d_secure]=any`), the amount in paise. Locally payment-service calls real Stripe test mode with `STRIPE_SECRET_KEY` from the environment, never committed; CI never calls Stripe.**
- Why the port (you): the saga's tests stay fast and don't depend on Stripe; Stripe is one swappable adapter (layer seams).
- Why the WireMock test too (Claude): the fake replaces exactly the code that builds the Stripe request; without it a typo in the idempotency key or 3-D Secure flag passes every workflow test. WireMock records requests, `stripe-mock` only validates their shape.
- Who: you (port, fake, real test mode locally); Claude (the adapter test, WireMock over stripe-mock).
- Interview: *"Your workflow tests fake Stripe. How do you know you send Stripe the right request?"*

## S-20. Stripe webhook and payment timeout (#52)

Already decided before this session and not reopened: S-16.9 (5-minute timeout, re-fetch), S-16.10 (public path, signature, consistency check), S-16.11 (no dedup gate, `evt_` log), S-18.9 (Cancel Funding), S-18.10 (Stripe first on timeout, act on the synchronous answer).

**S-20.1 One signal per meaning: `paymentSucceeded(pi_)` and `paymentCanceled(pi_)`. The webhook translates Stripe's event types into these; the workflow never sees a Stripe type. `refund.*` and `charge.dispute.*` are logged and answered 200 until #53/#54 give them signals.**
- Why per meaning (you): the webhook is an adapter, like `PaymentGateway` going out; Stripe's vocabulary stays at the edge.
- Rejected: one generic `stripeEvent(type, …)` signal (no interface change per event, but the workflow parses Stripe's types); signalling refund/dispute events to a workflow with no handler for them yet.
- Who: you (per meaning, log the rest); Claude (the two shapes and their costs).

**S-20.2 A verified event whose Top-up exists but doesn't match (the row's `pi_`, amount or currency) is not signalled. Stripe gets 200; a human gets an alert (ERROR log with a fixed marker) carrying the `evt_` id, the `pi_`, the top-up id, and expected vs received. The event is still written to the event log.**
- How it can happen (Claude): normally never, since we create the PaymentIntent ourselves from the row. A bug (paise ×100 twice), someone editing the PaymentIntent with our key (Stripe allows amount changes while `requires_payment_method`), or a second PaymentIntent for the same Top-up (Stripe forgets idempotency keys after 24 h, and our activity retries for as long as it takes). So a mismatch is a broken invariant, not a business outcome.
- Why no signal (you): nothing downstream can fix it automatically; it needs a human with the references.
- Why 200, not your first answer 409 (Claude pushed back): the response is read by Stripe's delivery system, not a person. Any non-2xx is retried for up to three days and can't succeed, and an endpoint that keeps failing can be disabled, which stops every webhook. 5xx is only for our failures, where a retry helps.
- Who: you (no signal, human alert with references); Claude (the ways it happens, 200 over 409).
- Interview: *"Stripe sends you a webhook that contradicts your data. What do you return?"*

**~~S-20.3 The 5 minutes are a constant in workflow code.~~** Superseded by S-25.5 (2026-11-25): the "revisit" below happened; the window is now workflow `Input` from a config property.
- What Claude taught: the timer's duration is recorded in history and the Temporal server holds the timer, so a deploy that changes the constant leaves running workflows on their old timer and only new ones get the new value; replay compares the command (a timer started), not its duration. What would break replay is reading a config property inside workflow code (two workers with different config replay differently); a configurable value must come in through the workflow's `Input`.
- Why a constant (you asked for the more robust option; Claude: both are equally replay-safe, the constant has one less moving part, and the tests skip time). Revisit: per-environment timeouts → move it to `Input`.
- Who: you (constant); Claude (the replay facts, the choice between two safe options).

**S-20.4 When our cancel is refused because the PaymentIntent is `processing`, the workflow polls Stripe: a timer, then retrieve the PaymentIntent and branch (`succeeded` → fund; back to `requires_payment_method` → the cancel path; still `processing` → wait again). First check after 1 minute, doubling, at most 1 hour apart, forever; an alert after 10 checks (about 5 hours). A signal ends any wait at once.**
- Why ask Stripe instead of only waiting for the webhook (you): `processing` is a pending answer; Stripe is the truth (S-18.10). Why keep going after the alert (you, Claude's correction): we can't cancel money in flight, so the workflow must stay ready; and polling, not only waiting on a signal, since a lost webhook would otherwise strand it forever.
- Why exponential, not a fixed 5 minutes (Claude, you asked what is usual): a card in `processing` usually settles in seconds to minutes, so a fixed interval is too slow at first and too chatty later; Stripe's own webhook retries back off the same way.
- Why the loop is in the workflow, not an activity's retry policy (Claude): "still processing" is a successful answer, not a failure; throwing to get retries would mix "Stripe is down" with "Stripe says wait" and lose the count the alert needs.
- Not built: Continue-As-New. Each round adds a few history events; at one an hour the ~50k-event limit is more than a year away, and a human resolves it long before. Documented as the escape hatch.
- Who: you (wait then ask Stripe, backoff, alert after 10, keep the workflow up); Claude (the numbers, keep polling after the alert, the loop's home, the history limit).
- Interview: *"Your cancel is refused because the payment is still processing. Now what?"*

**S-20.5 New Top-up state FAILED: CREATED → FAILED when creating the PaymentIntent fails non-retryably. The workflow compensates first: `CancelFunding` releases Open Funding's reservation (the Funding ends CANCELLED, no new Funding status), then marks the Top-up FAILED and alerts. Resolves #51's open consequence (a PENDING Funding left behind).**
- Why on the Top-up only (you, after Claude asked which row): from the Wallet's side nothing moved and the reservation is released, which is exactly CANCELLED; why it failed is payment-service's fact.
- Why a new state, not CANCELLED or REFUSED (you): CANCELLED means the Customer never paid; REFUSED means our rules said no. This is "we couldn't start the payment".
- The only non-retryable causes are ours: Stripe rejected the request (a bug), our key (misconfiguration), an idempotency conflict (a bug).
- Who: you (compensate, FAILED on the Top-up); Claude (which row, why not CANCELLED/REFUSED).

**S-20.6 A FAILED Top-up answers the POST (first time and every repeat with the same key) with 500 `PAYMENT_TOP_UP_FAILED`: no card was charged, try again later with a new key, quote the top-up id. `GET /v1/top-ups/{id}` returns 200 with state FAILED and that code. One code, no per-cause reasons.**
- Why one code (Claude pushed back on "return the reason"): every cause is our fault and the Customer's next step is the same for each; per-cause codes would leak internals or say nothing more. You kept the requirement that the answer is clear and actionable.
- Why 500 (you): our fault. Rejected: 502 (honest, but tells the client there's an upstream), 503 (says "retry", but the same key returns the same failure).
- Who: you (clear FAILED, actionable, 500); Claude (one code, what each status implies).

**S-20.7 The rest of the timeout path, from S-16.9/S-18.9/S-18.10 made concrete: the timer fires → cancel the PaymentIntent at Stripe → `canceled` → `CancelFunding` → CANCELLED; `succeeded` → PAID → FundWallet → FUNDED; `processing` → S-20.4. A `paymentCanceled` signal before the timer → `CancelFunding` → CANCELLED without calling Stripe. `CancelFunding` answering COMPLETED or DECLINED can't happen here: alert, no automatic action.**

**S-20.8 Webhook outcomes: bad or old signature → 400, nothing signalled; a PaymentIntent event with no `top_up_id`, or for a Top-up we don't have → log, 200; mismatch → S-20.2; consistent → signal, 200; workflow already closed → read the row: agrees with the event → 200, contradicts → 200 + alert; Temporal unreachable → 503 so Stripe retries. Every event answered 200 is written to the event log (`evt_` primary key, `ON CONFLICT DO NOTHING`), extending S-16.11's "after a successful signal" to mismatches and unknown Top-ups: it's an audit trail.**
- Who: Claude (assembled from S-16.10/S-16.11 and the answers above); you approved the whole design ("lgtm").

## S-21. Refund on a declined Funding (#53)

Already decided before this session and not reopened (ADR-0013, #53's scope): only a business Declined from FundWallet triggers a refund; infrastructure failures are retried and alerted, never compensated; the refund is an activity idempotent on a key from the top-up id; workflow changes are guarded with `Workflow.getVersion`. FundWallet answering DECLINED has already ended the Funding in wallet-service, so the refund is the only compensation left.

**S-21.1 New Top-up states: PAID → REFUNDING → REFUNDED | REFUND_FAILED. REFUNDING is written before the refund is requested from Stripe. Only PAID can move to REFUNDING; a FUNDED Top-up never does (money in the Wallet coming back is a dispute, #54, or out of scope). V3 migration adds the states to `ck_top_up_state`; V2 is not edited, though unmerged, since local databases already hold its checksum.**
- Why an in-between state (you): without it the Top-up stays PAID, and GET tells the Customer "charged, on its way to your Wallet" for the days a refund can take.
- Why written before the Stripe call (Claude): Temporal makes either order crash-safe; this one means our row never claims less than is happening.
- Name: you proposed REFUNDING or REFUND_IN_PROGRESS; REFUNDING (Claude) matches the other states, short words about the money (PAID, FUNDED), and the verb form already says "in progress".
- Who: you (the state, the transitions, shown in the API); Claude (the name, the write order, V3 over editing V2).

**S-21.2 `refusalReason` / `refusal_reason` is renamed `walletDeclineReason` / `wallet_decline_reason`, and holds wallet-service's `WALLET_…` code whenever the Wallet said no: REFUSED (before the charge), REFUNDING, REFUNDED and REFUND_FAILED (after it). The check becomes: a reason ⇔ state in (REFUSED, REFUNDING, REFUNDED, REFUND_FAILED).**
- Why tell the Customer (you): a charge coming back with no reason reads as a bug; give an accurate reason without exposing internals. Claude: the `WALLET_…` codes are already that, ADR-0012's public codes, shown for REFUSED today.
- Why one field named for its source (Claude, after you asked for something better than a separate field): the state says what happened, the field says why the Wallet said no. A separate `refundReason` would carry the same codes from the same source, and every client would need a table of which field to read per state; reusing `refusalReason` would say "refused" for a Top-up that wasn't. The rename is free while M3 is unmerged.
- Rejected: a separate refund reason field; reusing `refusalReason` as named.
- Who: you (show a reason, a separate field or better); Claude (the rename and the constraint).

**S-21.3 A REFUND_FAILED Top-up shows `failureCode: PAYMENT_REFUND_FAILED`: our code, meaning "your money is with us; contact support". Stripe's `failure_reason` goes into the alert only, never the API. No support system is built; the code is the contract a client would map to a "contact support" screen.**
- When a refund really fails (Claude, you asked whether Stripe being down is one): it isn't; that's infrastructure, retried for as long as it takes under the same idempotency key. REFUND_FAILED is Stripe accepting the refund and the card network returning it, usually days later: the card closed, cancelled, lost or stolen since the charge; the issuer declining the credit; rarely our Stripe balance too low. Stripe sends `refund.failed` and the money lands back in our Stripe balance. Retrying fails the same way, so it ends with a human, who pays the Customer some other way.
- Why the Customer sees it (you, Claude agreeing): we owe them money and they must act; showing REFUNDING would have them wait for money that never arrives.
- Why our code, not Stripe's reason (Claude): `failureCode` already means "we failed you" (`PAYMENT_TOP_UP_FAILED`, S-20.6); Stripe's vocabulary stays behind the adapter so the API survives a provider change; `lost_or_stolen_card` is a fraud signal, not Customer text.
- Who: you (our own "contact support" code, no support system); Claude (when refunds fail, `failureCode` reuse, Stripe's reason internal only).
- Interview: *"The card was charged, the Wallet refused, and the refund failed. Where is the money, and what do you do?"*

**S-21.4 The `Refund` activity (in `PaymentActivities`) refunds the PaymentIntent in full with idempotency key `refund-<topUpId>`. If Stripe answers that the charge is already refunded, the activity looks up the existing refund on the PaymentIntent and the workflow adopts it: it waits for that refund's final state as if it had created it (S-21.6). The Top-up becomes REFUNDED only when a refund succeeds.**
- Why the prefix (Claude, your key): Stripe's idempotency keys are account-wide; the bare top-up id is already the PaymentIntent's key, and reusing it on another endpoint with other parameters is an idempotency error, which would read as a refusal.
- Why no double refund after Stripe forgets the key at 24 h (Claude): the refund is always the full amount, and Stripe won't refund more than was charged; a second request fails "already refunded" and is adopted. The money rule is the real guard; the key saves a round trip inside 24 h.
- Why adopt, not jump to REFUNDED (Claude correcting your "already refunded → REFUNDED"): "already refunded" means a refund exists, not that it reached the card. A dashboard refund (after #52's "refund it by hand" alert) can still be pending or fail days later.
- Who: you (the key, already refunded ends well); Claude (why the prefix, the 24 h guard, adopt and wait).

**S-21.5 Stripe refusing to create the refund: a disputed charge → REFUNDING → DISPUTED, no refund, an alert that says not to pay out by hand; any other refusal (our request wrong, a bug) is non-retryable → REFUND_FAILED with an alert (S-21.3). DISPUTED is a new final Top-up state, the end of the Top-up's own story; #54's dispute workflow owns the money from there. It keeps `walletDeclineReason`, no `failureCode`. S-21.2's check adds DISPUTED.**
- Why not "contact support" for a dispute (Claude pushed back on your "customer support"): the money isn't stuck, the Customer's bank is already pulling it back; a support payout plus a won dispute pays them twice, and `PAYMENT_REFUND_FAILED` would mislead them.
- Why the state now (you, option 2): an honest ending from the first build. Rejected: option 1, REFUND_FAILED with a "disputed" alert until #54 (nothing new now, but tells the Customer to contact support while their bank handles it).
- Cost: #53 adds a state #54 designs fully.
- Who: you (support for real refusals, DISPUTED now); Claude (dispute ≠ stuck money, the two options).
- Interview: *"You try to refund a charge and Stripe says it's disputed. What now?"*

**S-21.6 Stripe `succeeded` → REFUNDED, and the workflow stays open 30 days after it (a timer) so a late `refund.failed` moves the Top-up REFUNDED → REFUND_FAILED through the same code as an early one (option A). A `refund.failed` after the 30 days reaches a closed workflow and takes S-20.8's "contradicts the row → 200 + alert" path; #55's reconciliation is the backstop. REFUNDED therefore has an outgoing transition and isn't final in `TopUpState`'s sense; the workflow ends at the timer.**
- What Claude checked (Stripe's refund docs, after you asked why a failure could follow a success): a card refund "can fail if the customer's bank or card issuer can't process it", up to 30 days later; money returns to our Stripe balance with `refund.failed`. The docs don't say whether a card refund shows `succeeded` first; Claude's earlier "succeeded → failed" was stated more strongly than the docs support, and was corrected. Why "succeeded" can't be the bank's confirmation: a card refund is a credit pushed through the network and posted in batches days later (the Customer sees it in 5–10 business days); nobody answers in real time.
- Why 30 days after `succeeded`, not after creation (Claude): the docs give both "from the post date" and "from requesting the refund"; counting from the later point covers both.
- Rejected: option B, REFUNDED final and the workflow ends (simpler, but the Customer's row says REFUNDED while the money is back with us, and the fix depends on someone reading an alert).
- Cost: a month-long workflow per refund (one timer, a handful of history events; no Continue-As-New needed); REFUNDED isn't terminal.
- Who: you (option A); Claude (the docs, why not bank confirmation, the 30-day count).
- Interview: *"Stripe says the refund succeeded. Is the Customer's money back?"*

**S-21.7 While the refund is `pending`: #52's loop (S-20.4) — first re-fetch after 1 minute, doubling, at most 1 hour apart; an alert after 10 checks (about 5 hours); keep checking until Stripe answers finally. A signal ends any wait.**
- Why the same numbers (you, Claude agreeing): for cards, pending mostly means our Stripe balance can't cover the refund (an operations problem, so 5 hours is time to top it up), and Stripe itself fails it with `insufficient_funds` after 45 days, so "until it answers" is bounded.
- Who: you; Claude (what pending means for cards, the 45-day bound).

**S-21.8 A refund `canceled` (a human, from the Stripe dashboard, within 30 minutes of creation; card refunds can't be cancelled by API) → REFUND_FAILED with an alert.**
- Why (Claude proposed, you agreed): someone stopped it on purpose and the money is still with us; it needs a human, not a silent retry.
- Who: Claude; you agreed.

**S-21.9 A human closes the loop: an `ops`-only endpoint (`POST /v1/top-ups/{id}/manual-settlement`, shape settled in the build) runs a use case that moves REFUND_FAILED → REFUNDED_MANUALLY, guarded like every transition (`canMoveTo`, `WHERE state = :from`). The workflow has already ended at REFUND_FAILED; this is a row transition, not a signal. REFUNDED_MANUALLY: the Customer has their money back, paid outside Stripe; `failureCode` clears, `walletDeclineReason` stays. Role gate per ADR-0009 (`ops` realm role) and ADR-0010 (403 for `ops`-only actions).**
- Why (you): it's one state and one transition, no finance logic; the Customer's view should end honestly instead of "contact support" forever.
- Why an endpoint, not a signal (Claude, option B, you chose it): a signal needs a running workflow; keeping it open at REFUND_FAILED would still miss S-21.6's after-30-days case, whose workflow is closed. One path covers both.
- Name (Claude, you agreed): REFUNDED_MANUALLY says what happened; you proposed REFUND_FINALIZED, but every ending is final.
- Rejected: option 1, nothing (Customer told "contact support" forever); option A, the workflow waits for a `refundSettledManually` signal.
- Who: you (close the loop, B); Claude (signal vs endpoint, the name).

**S-21.10 A `refund.failed` for a REFUNDED Top-up whose workflow has closed (after S-21.6's 30 days): the webhook moves the row REFUNDED → REFUND_FAILED through a use case, and alerts. An exception to S-20.8's "workflow closed, contradicts the row → 200 + alert", for this one case. Every failed refund therefore ends at REFUND_FAILED, and S-21.9's endpoint accepts only REFUND_FAILED.**
- The gap (Claude, found writing S-21.9 down): as recorded, the after-30-days case stayed REFUNDED, which the endpoint can't settle, and the Customer's view said REFUNDED while the money was back with us.
- Rejected: option 2, the endpoint also accepts REFUNDED (S-20.8 stays alert-only, but an operator acting inside the 30 days races the open workflow, whose guarded write then fails; and the Customer is never told to contact support).
- Cost: the webhook writes a Top-up state, so far only the workflow's job.
- Who: you (option 1); Claude (the gap, both options).

**S-21.11 `Workflow.getVersion` guards the DECLINED branch of `fund()`: old histories keep #52's behaviour (alert, non-retryable `FundingDeclinedAfterPayment`), every workflow reaching the branch after the deploy refunds, including ones started before it. A replay test runs a history recorded under #52's code. Top-ups #52 already stranded (PAID, workflow failed) get no repair path: documented only.**
- What Claude taught: replay re-runs the code against the history and the commands must match; the new branch emits commands (the REFUNDING write, `Refund`) the old history lacks. The marker is recorded when a workflow first reaches the branch, so only workflows that already hit the decline keep the old path, and those have failed and closed.
- Why document only (you): nothing has been deployed, so stranded Top-ups exist only in local test databases.
- What a real deploy would need (documented, not built): find PAID Top-ups whose workflow failed with `FundingDeclinedAfterPayment`, check each in Stripe (the alert said "refund it by hand", so some may be refunded), and start a refund workflow for the rest; S-21.4's adopt rule makes that safe for one already refunded by hand.
- Rejected: option 2, an `ops` repair action that starts a refund workflow for a stranded PAID Top-up (code and tests for a case that can't exist yet).
- Who: you (document only); Claude (what getVersion covers, the deploy recipe).
- Interview: *"You change a workflow that has running instances. What breaks, and how do you ship it?"*

**S-21.12 A `refund.*` event finds its Top-up by the refund's `payment_intent`: the row whose `payment_intent_id` matches (unique, so already indexed by `uq_top_up_payment_intent`). Then as for PaymentIntent events: one signal per meaning (`refundSucceeded`, `refundFailed`, `refundCanceled`, carrying the `re_` id), the event log, S-21.10 when the workflow is closed. The workflow knows its refund's `re_` id (created or adopted) and ignores events for any other refund, like `isOurs` for PaymentIntents.**
- Why (you, option 2): it works for every refund, including an adopted one made in the dashboard, which has none of our metadata.
- Rejected: option 1, `top_up_id` in the Refund's metadata (same as PaymentIntents, but blind to adopted refunds).
- Cost: a second routing rule next to the metadata one.
- Who: you (follow `payment_intent`); Claude (both options, the `re_` check).

**S-21.13 The Top-up's compensations run through Temporal's `Saga` class (amended 2026-11-21, after #53 was built). Each step that changes another system registers its compensation where the step succeeds: Open Funding → `FundingRelease`; the payment → `RefundCompensation`. Every business no calls `saga.compensate()`, which unwinds what was registered, in reverse: Stripe refusing the PaymentIntent and a cancelled payment release the Funding; a declined FundWallet refunds, then releases. FundWallet is the pivot: nothing after it can fail, so it registers nothing. An outage retries and never compensates (ADR-0013), so `compensate()` is called only on named outcomes, never from a catch-all. Options: sequential, stop at the first compensation that throws. Each compensation handles its own business failures, so a throw is a broken invariant and fails the workflow.** *(Superseded for the throw by S-21.14: no compensation now fails the workflow.)*
- Release after a declined FundWallet: the failed pivot ends the Funding DECLINED inside wallet-service's own transaction, so the release finds it already released. Compensations are idempotent, so DECLINED counts as done, like CANCELLED. Only COMPLETED (money in a Wallet the saga is unwinding) alerts (row 0.32).
- The 30-day watch after a succeeded refund runs after `compensate()`, not inside it. It's aftercare for the refund, not part of undoing the charge, and it keeps the release from waiting 30 days.
- The decline reason is known only after FundWallet, while the refund's compensation is registered at the payment. The lambda reads it from a field set just before `compensate()`.
- Why (you): one reader-visible pattern for the saga. `addCompensation` beside each step says what is undoable and how, and the workflow reads as a straight line. A second compensation was already there: #52's release on FAILED/CANCELLED had been hand-written. Claude first argued against `Saga` ("one compensation, triggered by a result, not an exception") and was wrong on two counts: `compensate()` needs no `catch`, and the release made it two compensations.
- Rejected: hand-written branches (the #53 build); a second `Saga` started at the payment so the release would lapse (two stacks to explain, for one call saved); a conditional release (`if` not declined), which is the bookkeeping `Saga` exists to remove.
- Cost: one extra `CancelFunding` on the decline path, a locked read in wallet-service that changes nothing. The version-1 branch of `refund-on-decline` now has one more command. Its histories exist only in tests and local runs, since #53 has never been merged or deployed, so it was redefined rather than bumped to version 2. A local workflow in its 30-day watch under the old code would fail replay: restart local Temporal.
- Who: you (use `Saga`, split the file); Claude (the release semantics, the watch outside `compensate()`, no version bump).

**S-21.14 A compensation that breaks never closes the workflow (2026-11-21, after the `Saga` refactor). "Breaks" means an activity failing in a way no code names, which is a bug or a broken invariant, never a business no and never an outage (retried forever). The two compensations hold differently:**
- **Refund (option 3, hold for a human).** Any `ActivityFailure` out of the refund compensation is caught inside it, so the saga never sees it. New state REFUND_NEEDS_ATTENTION, entered from REFUNDING, or from PAID when the first move broke. Marking the row is best effort: if that move breaks too, the workflow still holds and the alert says the row is behind. An alert at once, then one every 24 h, forever. Leaves by `POST /v1/top-ups/{id}/refund-retry` (back to REFUNDING and the whole refund again, safe because the refund key is idempotent on the Top-up id; breaking again holds again with a fresh alert) or by the existing `POST /v1/top-ups/{id}/manual-settlement`, which now also covers a held refund (REFUNDED_MANUALLY). The release runs after either, because the saga only moves on once the hold resolves.
- **Release (amended 2026-11-21, same day: retry the call itself).** Cancel Funding failing outright alerts and is called again, each time a new activity, on `StatusPolling`'s schedule (1 min doubling to 1 h, then hourly), alerting again every 24 h while it keeps failing, forever. Once wallet-service is fixed the next call succeeds and the saga finishes by itself. Why (you, "make the release retry the call itself with alerts"): under option 2 a fix in wallet-service, the likely place for the bug, couldn't move the workflow on, because the failure is in the history; only a deploy or a reset could. Cost: about 11 history events per call, hourly, so a release failing for months would approach Temporal's 50k-event limit after roughly six months; not handled (continue-as-new would be the fix). The replaced option:
- *(Superseded)* **Release (option 2, fail the workflow task).** Cancel Funding failing outright is rethrown as a plain exception (`FundingRelease.StuckException`, not a `TemporalFailure`), which fails the workflow *task*, not the workflow. Temporal retries the task; each attempt alerts. The failure is in the history, so a wallet-service that answers again doesn't move it on: only a deploy of workflow code that handles it, or a Temporal reset to before CancelFunding. Applies on every path the release runs (FAILED, CANCELLED, after a decline).
- Only an `ActivityFailure` holds the refund. A plain exception from our own workflow code is left to fail the workflow task, since a deploy fixes that and resumes; catching it would record hold commands a fixed replay wouldn't produce.
- Operator decisions are Temporal Updates with validators, not Signals: a Top-up that isn't holding is rejected (409), and the endpoint answers 200 with the state the workflow has just written. The workflow stays the row's only writer while it's open. REFUND_FAILED (workflow closed) is still settled by a row transition.
- Codes: retry on anything else is 409 `PAYMENT_TOP_UP_NOT_NEEDING_ATTENTION`; manual settlement's 409 renamed from `PAYMENT_TOP_UP_NOT_REFUND_FAILED` to `PAYMENT_TOP_UP_NOT_SETTLEABLE` (two states now). Both endpoints `ops`-only, 403 `PAYMENT_OPS_ONLY`; new action `RETRY_TOP_UP_REFUND`. 503 `TEMPORARILY_UNAVAILABLE` if Temporal can't be reached. The Customer sees state REFUND_NEEDS_ATTENTION with `failureCode` `PAYMENT_REFUND_FAILED`, the same "contact support" as a failed refund.
- Schema: a new migration V5 (V4 left alone, Flyway checksums). The state joins `ck_top_up_state`, `ck_top_up_wallet_decline`, `ck_top_up_payment_intent`; a held Top-up has no refund id, so `ck_top_up_refund` is unchanged (the design said "allow `refund_id`"; nothing writes one on the way in, so allowing it would only loosen the check).
- Out of scope: an unexpected failure during the 30-day watch, after the refund succeeded. It still fails the workflow: the money is back with the Customer, and the webhook still records a late failure (S-21.10).
- Why (you): "if our code breaks, we can't do refunds automatically; all we can do is hold the state." A charged card must never end on a closed workflow nobody looks at, and an automatic retry would just repeat the bug. For the release, a stuck workflow and a reset are acceptable for something this rare.
- Rejected: failing the workflow (the #53 behaviour; forgets a Customer who is owed); retrying the broken step automatically with backoff (repeats a bug forever, and for the refund hides it); signals for the operator's decision (no rejection, no answer to return); a new hold state for the release (no Customer-visible effect, and the reset is the real fix).
- Cost: a new state, migration, two Updates, a use case, an endpoint, an authz action. The release's alert repeats on every workflow-task attempt, so alerting must dedupe it. The version-1 branch of `refund-on-decline` again changes in place (no histories outside tests and local runs).
- Who: you (option 3 for the refund, option 2 for the release; a new state; retry and manual; an ops endpoint; daily alerts forever; back to holding when a retry breaks); Claude (Updates over Signals, `ActivityFailure` only, best-effort marking, the code names, no `refund_id` on the hold).

## S-22. Disputes, minimum (#54)

Already decided before this session and not reopened: S-16.15 (one Dispute workflow per Stripe dispute, Signal-With-Start from `charge.dispute.created` and `closed`, a per-Wallet Disputed Customer Ledger Account holding up to the disputed amount, an alert; won → release, lost → Funding Clearing, shortfall by hand; the deferred list), S-16.12 (dispute events routed by `pi_` on the Top-up row), S-21.5 (DISPUTED Top-ups). ADR-0013's split stands: the workflow lives in payment-service, wallet-service runs its own activities on its own task queue.

What Claude taught first (you hadn't met disputes before): the money leaves us the day a dispute opens. The Customer's bank provisionally credits their card and Stripe debits the disputed amount plus a fee from our Stripe balance. The dispute is between FlowPay and the issuer: we win (Stripe gives it back, the Customer really paid) or lose (gone for good). So a FUNDED Top-up under dispute lets the Customer spend the money twice unless we hold it.

Corrections from Stripe's docs (Claude checked how-disputes-work, the event types and the dispute object, 2026-11-23): Claude first said status only moves forward; wrong, a dispute can move **lost → won** ("late win"), and there are `appeal_*` and `prevented` statuses (ten in all). The API's example id is `du_…`, not `dp_…`: **the dispute id is an opaque string, never checked by prefix** (S-16.15's `dp_` is illustrative). `charge.dispute.closed` fires on `won`, `lost` and `warning_closed`. Not in the docs: whether an inquiry fires `charge.dispute.created`, whether an escalated inquiry keeps its id, and which event announces the escalation (Claude had said it believed `created` fires; unconfirmed). `funds_withdrawn`, `funds_reinstated` and `updated` exist; we don't subscribe.

**S-22.1 The hold follows the money: hold only when this Top-up's money reached the Main Balance. FUNDED → hold. REFUNDED → no hold; alert when the dispute opens, so a human sends the refund as evidence before `evidence_due_by`. DISPUTED (S-21.5) → no hold; on a win, alert that a refund is owed. In flight (PAID, REFUNDING, REFUND_NEEDS_ATTENTION) → wait until the Top-up is final, then the rule above. A state where a dispute can't be (AWAITING_PAYMENT, CANCELLED, FAILED, REFUSED) or an unknown `pi_` → no hold, alert.**
- Why only the disputed amount, not freezing the Wallet (you): the hold already covers our risk on this charge; a dispute isn't proof of fraud (unrecognised or "charged twice" charges), and freezing over a small dispute punishes a Customer who may be right. The alerted human can still freeze by hand.
- Why REFUNDED happens at all (Claude, you first said a dispute "makes no sense" there): a refund takes 5–10 days to show on the statement, so Customers dispute anyway. The risk is paying twice; refund evidence usually wins it.
- Why DISPUTED needs a refund on a win (Claude): the Wallet declined, so the Customer never got anything; a won dispute returns their money to us, and Stripe allows a refund once the dispute is closed. Lost needs nothing: the chargeback was the refund we owed.
- Why wait for in-flight Top-ups (you, "the easy path"): reading PAID, deciding "no money, no hold", and then FundWallet landing it a second later leaves money nobody ever holds.
- Who: you (hold the amount, human for REFUNDED and DISPUTED, wait for in flight); Claude (the money model, why REFUNDED happens, the alert timing per case, "the hold follows the money").
- Interview: *"A Customer disputes a top-up they've already spent. What happens to the money?"*
- **Amended (build, 2026-11-23): the states S-22.1 left out.** REFUND_FAILED → no hold, alert (we still owe the Customer; the dispute is about to repay them through their bank, so the human must not also pay them by hand). REFUNDED_MANUALLY → no hold, alert, like REFUNDED: the Customer already has the money, so a human sends the manual payment as evidence. REFUNDED counts as settled for the dispute and is not waited on, though `TopUpState.isFinal()` says it isn't (it can still move to REFUND_FAILED): the money never reached the Main Balance either way, and a later REFUND_FAILED already alerts through the webhook (S-21.10).
  - Who: you (REFUND_FAILED alerts; REFUNDED → REFUND_FAILED alerts a human); Claude found the gaps and the never-ending wait on REFUNDED, and pushed back on your "REFUNDED_MANUALLY, nothing to do" (unanswered, the dispute is lost by default and the Customer is paid twice). You agreed.
- **Amended (build, 2026-11-23): AWAITING_PAYMENT is in flight, not "a state where a dispute can't be".** Stripe only disputes a charge that succeeded, so a dispute on a Top-up we still have as AWAITING_PAYMENT means our row is behind (a webhook late or lost), not that nobody paid. The Top-up workflow's own check of Stripe (S-20.4) moves it to PAID and FUNDED; the Dispute workflow waits for that like PAID, then holds. CANCELLED, FAILED and REFUSED stay "can't be": alert, no hold.
  - Rejected: "reject the payment" (you, first answer: "if it's not paid, why take the dispute in?"). Claude: the card is charged and Stripe has already taken the disputed money; a succeeded PaymentIntent can't be cancelled. Then you chose "in flight".
  - Rule taught: our state is a belief about the provider's; an event from the provider that contradicts it says our belief is stale.
  - Who: you (in flight); Claude (why a dispute proves the payment).
- **Amended (build, 2026-11-23): every dispute on a Top-up with no hold alerts again when it closes, whichever way.** REFUNDED or REFUNDED_MANUALLY lost: paid twice, recover it; won: nothing owed. REFUND_FAILED lost: the bank repaid them, stop any manual payment; won: we still owe them. DISPUTED won: refund owed; lost: nothing to do. CANCELLED, FAILED, REFUSED: investigate. You also restated why the opening alert for REFUNDED_MANUALLY matters: the manual payment goes to Stripe as evidence, or we pay twice.
  - Who: you ("every case alert"); Claude (the per-case wording).

**S-22.2 The Dispute workflow learns the Top-up is final by polling its state through an activity, with backoff. The Top-up workflow is untouched.**
- What Claude taught: a workflow can only await its own children; the Top-up workflow wasn't started by the Dispute workflow, so it can't be awaited.
- Rejected: a new "in progress" boolean (the Top-up state already is that flag, and a flag wakes no one; it's polling anyway); the Top-up workflow signalling the Dispute workflow when it ends (instant, and correct if each side commits its write before reading the other's, so at least one sees the other even at READ COMMITTED; but it changes a working workflow behind `getVersion`, couples it to disputes, and leans on a write-then-read order easy to break later).
- Cost: minutes of latency, which disputes don't need; history grows per poll, so the poll backs off (a long REFUND_NEEDS_ATTENTION wait would otherwise pile up events).
- Who: you (polling with backoff, Top-up workflow untouched); Claude (no awaiting a non-child, both options, the race argument).
- Interview: *"Two workflows, started separately, and one must wait for the other. How?"*

**S-22.3 Hold size: `min(disputed amount, Main Balance)`, measured when the hold runs, under the Wallet lock; never below zero (#54 acceptance). The hold never grows: money arriving while the dispute is open stays spendable. The unheld part is the shortfall, stored as a number on the Dispute record. On a loss the alert carries it; Funding Clearing is then short by it against what Stripe took, handled by hand (S-16.15).**
- Why measure at hold time (Claude): the poll can put days between the webhook and the hold; the Customer may spend in between.
- Why the shortfall isn't a debt (Claude pushed back on your debt field / debt account): while the dispute is open it's exposure, not debt. If we win, the Customer owes nothing, and a debt recorded at hold time would have to be reversed after we'd been warning them about money they never owed. A debt exists only after a loss.
- Why not a debt field on the Wallet (Claude): money outside the ledger, a second record that drifts from the Postings. Your account idea is the right shape: S-16.15's deferred Dispute Receivable.
- Deferred, your design (documented, not built): on a loss, the shortfall becomes a Dispute Receivable; top-ups repay it first; outflows are blocked while in debt; after weeks of warnings the account is closed and the debt written off as our loss (closing recovers nothing, it stops the loss growing).
- Why the hold doesn't grow (Claude): growing it is repay-first inflows applied to exposure that isn't debt yet.
- "Fill our pockets" corrected (Claude): a loss gains us nothing. Stripe already took the money; Funding Clearing mirrors money at Stripe, so Disputed → Clearing undoes that top-up's Funding in our books. The fee is our loss (deferred).
- Who: you (try the full amount, hold what's there, the collections idea, shortfall on the record, collections deferred); Claude (measure at hold time, exposure vs debt, no field outside the ledger, no growing).
- Interview: *"The Customer spent the money before disputing. Where does the loss sit in your ledger?"*
- **Amended (build, 2026-11-23): the hold is capped at the Top-up's amount too: `min(disputed, Top-up amount, Main Balance)`.** Stripe's disputed amount can differ from the charge (its docs: "usually because of currency fluctuation or because only part of the order is disputed"), so it can be a little more. Anything beyond the Top-up is part of the shortfall: a human asks the Customer for it rather than taking money that came from other Top-ups. A smaller disputed amount needs nothing new.
  - Who: you (take only the Top-up's amount, ask the Customer for the rest; first idea, hold the full amount "like normal"); Claude (the cost of the first idea: it freezes money from other Top-ups).

**S-22.4 Order and duplicates. Every webhook (signal) and every poll (S-22.7) goes through one step: map Stripe's status to ours (S-22.6), apply the guarded update, then run every money step that hasn't run yet. A duplicate is the same Stripe **event** id; `created` and `closed` share the dispute id. `closed / lost` seen first runs the hold and the forfeit back to back; `closed / won` seen first moves no money. A run that finds the Dispute record already final stops (except S-22.5's late win). The workflow-id reuse policy stays at its default, since a late win must be able to start a new run; the database is the lasting guard, because Temporal forgets finished workflows after retention.**
- Why act on the most final status, not arrival order (you: "closed is a better judge"): each event carries the whole dispute object.
- Why "save and judge" isn't enough for closed-first (Claude): the Customer already has the money back on their card; a loss still has to take it from the Main Balance. One code path (hold, then forfeit), not a second "direct" one.
- Why unique constraints alone don't protect (Claude, against your "DB unique constraints will always protect us"): they stop duplicate rows, not duplicate money moves. A fresh run started by a late `created` after retention inserts the Dispute, hits the unique id, carries on, and holds again, unless it checks the record's status and stops, and unless every money move is itself a keyed row (S-22.8).
- Who: you (closed decides, reject duplicates, DB as guard); Claude (event id vs dispute id, run the missing steps, the retention hole, the reuse policy).
- Interview: *"Webhook events arrive out of order and twice. How do you make the outcome the same?"*
- **Amended (build, 2026-11-23): for WON and LOST the money moves first and the status is written last.** "Apply the guarded update, then run the money steps" had a hole: a run that wrote LOST and then died before the forfeit (terminated by hand, or a non-retryable failure) left a record that every later run reads as final and stops at, with the money in Disputed for good. Written last, a final record means the money is settled; a run that died in between left it non-final, and the next one re-runs the steps (idempotent in wallet-service, S-22.8) and then writes the status. Non-final statuses (INQUIRY, OPEN) are still written before their step (the hold), since a non-final record never stops a run.
  - Rejected: a full compensation (you, first idea). Nothing needs undoing: the moves only go forward and each is keyed, so resuming finishes the job and rolling back would throw away progress. Reading the status as progress (you: "HELD, WON, LOST tell us the progress"): HELD is wallet-service's row, and the Dispute's status is Stripe's verdict, not our money's progress, unless the order makes it so.
  - What Claude taught: in Temporal a worker dying doesn't end a run (another replays it, activities retry), so the window is only a terminated run or a non-retryable failure, plus S-22.4's fresh run after retention.
  - Who: you (resume using Stripe's current data, which the fetch already gives every run); Claude (the hole, the reordering). You agreed.

**S-22.5 A late win (LOST → WON) alerts a human; no money moves. The dispute-hold row stays FORFEITED; the Dispute record moves LOST → WON and the alert says the Customer is owed the held amount back. LOST → WON is the only backward move allowed; any other (WON → LOST, a final status back to open) changes nothing and alerts.**
- How it arrives (Claude): the workflow has ended, so Signal-With-Start starts a new run, which reads LOST, applies the move, alerts and ends. The guarded update makes a duplicate a no-op.
- Rejected: moving the money back automatically (Funding Clearing → Main Balance) for a rare case.
- Who: you (alert); Claude (only-backward move, how it reaches us).

**S-22.6 The Dispute record (payment-service): dispute id, `payment_intent_id`, `top_up_id`, amount and currency, reason, `evidence_due_by`, shortfall, status, opened/closed timestamps. Our own status set, mapped from Stripe's: `warning_needs_response`, `warning_under_review` → INQUIRY; `needs_response`, `under_review`, `appeal_*` → OPEN; `won` → WON; `lost` → LOST; `warning_closed`, `prevented` → DROPPED. INQUIRY → OPEN → WON | LOST; INQUIRY → DROPPED; LOST → WON (S-22.5). An inquiry gets no hold: a record and an alert (answering it is how it doesn't escalate).**
- Fields: yours (id, `pi_`, amount, status, reason); Claude added `top_up_id` (our own link), currency (amounts are `Money`), `evidence_due_by` (S-22.1's REFUNDED alert), timestamps.
- Why our own set (Claude): the code only asks "is money at stake, has it been decided"; ten Stripe statuses leak the provider into every branch.
- DROPPED (Claude found the gap in your OPEN/WON/LOST/INQUIRY; you named it): `warning_closed` and `prevented` end with no chargeback, neither won nor lost, and are final.
- Why no hold on an inquiry (Claude): the docs describe the debit only for a regular dispute; the hold follows the money.
- Who: you (fields, the states, DROPPED, alert on late win); Claude (added fields, the mapping, the gap, no hold on an inquiry).
- **Amended (build, 2026-11-23): the shortfall is null until the hold has run, and a number once it has; that is how a run knows whether to release.** `closed / won` seen first (no hold) must move nothing, and a release with no hold row fails `DisputeHoldNotFound`; a late-win run starts fresh and remembers nothing, so the record has to say it. A number (₹0 when everything was held) means a hold row exists.
- **Amended (build, 2026-11-23): a dispute whose `pi_` matches no Top-up gets no record and no workflow: logged (`UNKNOWN_TOP_UP`) and alerted.** It isn't a dispute about a top-up of ours (a charge made by hand in the dashboard, another integration on the account, a `pi_` we failed to save); a human handles it. So `top_up_id` is required, with a foreign key to `top_up`.
  - Who: you (not a valid dispute for us, a human's job); Claude (the consequence for the column).

**S-22.7 The workflow doesn't trust webhooks to arrive: it waits with `Workflow.await(timeout, signal arrived)` and on each timeout fetches the dispute from Stripe's API, backing off to a cap of about one fetch a day. A webhook wakes it at once; the fetch is the safety net. The workflow ends on WON, LOST or DROPPED. No new event subscriptions: the fetch also catches an inquiry escalating by an event we don't subscribe to.**
- Why (you, Claude agreeing): Stripe retries a webhook for about 3 days; a dispute stays open 60–75 days, an inquiry up to 120.
- Cost: a few hundred fetches at most over a dispute's life, a small history, no continue-as-new.
- Accepted gap (Claude, you didn't object): ending on LOST means nothing watches for a late win; if that webhook is lost too, nobody notices.
- Rejected: subscribing to `funds_withdrawn` / `funds_reinstated` / `updated` (the fetch covers them).
- Who: you (poll Stripe with backoff, the end states); Claude (await-with-timeout, the daily cap, the gap).

**S-22.8 wallet-service: a dispute-hold row per dispute, keyed by the dispute id, `HELD → RELEASED | FORFEITED`, with `held_amount` (the row exists even when it's ₹0), `held_at` and `resolved_at`. Every move locks the whole Wallet first (`lockWithWholeWallet`), then looks the row up; a unique constraint on the dispute id is the backstop. Hold: a row found → return it; none → hold `min(disputed, Main Balance)` and insert HELD. Release/forfeit: HELD → move; already the requested state → done; the other final state → a bug, throw and alert. Won: Disputed → Main Balance; lost: Disputed → Funding Clearing.**
- **Amended (build, I-24.3):** "a later forfeit moves ₹0, no special case" was wrong (Claude). A Posting is never zero (`ck_posting_amount_non_zero`) and `JournalEntry.move` refuses a non-positive amount, so a ₹0 hold and its release or forfeit post no Journal Entry. The special case lives in the use cases (skip the posting) and the row (no Journal Entry ids exactly when nothing was held).
- Why two outcome states (Claude, you asked one RESOLVED or two): the outcomes move money differently, and a retry must know which happened; RELEASED-vs-asked-to-forfeit is a contradiction only two states can catch.
- Why not "DISPUTED" as the first state (Claude): it's already a TopUpState meaning something else, and wallet-service only knows money; the states say what happened to the money.
- Why a ₹0 row (Claude): a retried hold sees it ran; a later forfeit moves ₹0, no special case.
- Why lock the Wallet first (row 0.27, your rule, re-applied by Claude to your "if it can lock, it's present"): `FOR UPDATE` on a missing row locks nothing, so two first holds would both find nothing. The hold reads the balance to size itself anyway.
- Who: you (the row keyed by dispute id, like Funding; two states, the names, lock the Wallet); Claude (the names, ₹0 rows, the per-state outcomes).

**S-22.9 The Disputed account is a new Customer kind, `DISPUTED(true)`, created with every Wallet (provisioning creates it beside the Main Balance). A new migration (V5 in wallet-service) adds it to `ck_ledger_account_kind` and `ck_ledger_account_owner`, and a one-per-Wallet unique index like `uq_ledger_account_main_balance`. No backfill. The Balance Cap counts it with no new code: `Ledger.held` (`sumCustomerBalances`) and `LockedLedgerAccounts.heldBy` already sum every Customer account; a test proves it, which is row 0.20's deferred database test.**
- Why with every Wallet (you, Claude agreeing): `lockWithWholeWallet` refuses if a Wallet gains an account while it's being locked, so an account created on first hold would fail a concurrent Transfer or Funding.
- No backfill (you, over Claude's pushback): not a production system; you removed the local volumes, so no Wallet exists without one. Claude argued for one `INSERT … SELECT` (a migration that leaves existing rows without a required account is wrong for any database that holds them, and a reviewer would expect it; wiping also drops the Temporal databases in the same volume). Cost: V5 is only correct on an empty or fresh database.
- Who: you (with every Wallet, no backfill); Claude (Balance Cap already counts it, the constraint changes).

**S-22.10 Wallet status: the hold runs on a FROZEN Wallet; release and forfeit run whatever the status.**
- Why (you, Claude agreeing): a freeze stops money entering from or leaving to outside; these moves are between the Customer's own accounts, or settle with Funding Clearing. No use case freezes or closes a Wallet yet (the statuses are checked, nothing sets them), so money in a closed Wallet is manual anyway.
- Who: you.

**S-22.11 The Customer sees it: `disputedBalance` on `GET /v1/wallets/me` beside `mainBalance` (always present, zero when nothing is held); a dispute-hold `ActivitySource` with up to two items per row (the hold at `held_at`, the release or forfeit at `resolved_at`), none for a ₹0 hold; notifications `DISPUTE_HOLD_PLACED`, `DISPUTE_HOLD_RELEASED`, `DISPUTE_HOLD_FORFEITED` from wallet-service, the same way Funding's are sent, with a migration extending `ck_notification_type`. No hold (₹0, REFUNDED, DISPUTED, inquiries) → no notification; the alerted human contacts the Customer.**
- Name (Claude): not "held", which the code already uses for the sum over all Customer accounts (`BalanceCapUse.held`, `Ledger.held`).
- Who: you (show it apart, an Activity source, notify on hold and close); Claude (the name, two items per row, nothing for ₹0).
- Amended in the build session (2026-11-23), all yours unless marked:
  - **Notify at all?** You asked whether we should, and said you didn't know what's right. Claude laid out who a dispute's Wallet owner can be: the cardholder on purpose (friendly fraud: they already know), the cardholder by mistake (an unrecognised descriptor, a child, a double payment: the notification lets them withdraw the dispute, and we win), or a thief with a stolen card (the money is already held when they're told, so it tips them off to nothing they can act on). Notifying hurts none and helps one; silence helps none. You: "might as well send it." Claude added that payment providers generally tell the account holder about held money, so you landed where the industry does.
  - **Activity items (option C).** Hold OUT, release IN; a loss adds no item, and the hold item's status follows the dispute: `HELD`, `RELEASED`, `LOST`. You first said the forfeit should "show as lost", then asked whether to add a direction or leave it out. Claude: a forfeit moves Disputed → Funding Clearing, not the Main Balance, so as OUT the list would count the money leaving twice. Rejected: (A) a third direction `NONE`, every client handling a value for one item; (B) a null direction, ambiguous and breaking clients that assume IN/OUT. Cost of C: "two items per row" becomes two on a win, one otherwise, and a loss has no dated item of its own (the notification says when). The three statuses are new values clients must learn (Claude: `PENDING` not reused, since to a client it means money hasn't moved yet).
  - **Name the top-up.** Both items carry `fundingId` (the hold has no endpoint; the app opens the Funding), and the notifications name the top-up by amount and date. Why (you): "it will help an innocent user to identify their mistake."
  - **Wording.** Crisp, not revealing (you). Claude changed "funded back" (Funding means a top-up arriving) and "charged" (a loss takes nothing new) and drafted the three messages; you accepted them. Dates in IST (Claude; FlowPay is INR-only). Never who disputed or why, never the Shortfall.

**S-22.12 Dispute events have their own webhook endpoint (`/webhooks/stripe/disputes`) with their own signing secret; each endpoint alerts on the other's event types (`MISROUTED`). The dispute endpoint handles `charge.dispute.created` and `charge.dispute.closed` only; other `charge.dispute.*` are logged `IGNORED`. A dispute in a currency other than its Top-up's, or one FlowPay doesn't hold, is `MISMATCH` and alerts. A Stripe status the mapping doesn't know is `UNKNOWN_STATUS` and alerts; nothing acts on it.** (Build session, 2026-11-23.)
- Why a second endpoint (you): the webhook intake lived in `topup`, and `dispute` depends on `topup` to find the Top-up by `pi_`. Routing disputes from `topup` would have made the two packages depend on each other. Two endpoints keep the arrow one-way: `topup` never learns disputes exist. Claude first explained the cycle with a "departments" picture after you said you didn't follow it.
- Cost (Claude): two secrets (locally the same value, since `stripe listen` signs every forward with one), and a dashboard mistake fails silently: a dispute event ticked only on the top-up endpoint would be ignored, no workflow would start, and S-22.7's fetch can't help because it runs inside that workflow. Hence the cross-alert.
- Rejected: one endpoint in its own `webhook` package above both features (Claude offered it as the alternative; it keeps one secret and one dashboard setting but moves existing code out of `topup`).
- Allowlist (you: "a set of our considered events in the codebase, only handle those"): an event type we've never read about never drives a money move; the fetch covers `updated` and `funds_*`.
- Currency (you asked "if it's not even possible legitimately, do we need to check?"; Claude): Stripe disputes in the charge's currency, so it can't happen legitimately. The check stays because the code must do something with it anyway: without it, a held currency that differs would fail the Dispute's foreign key on every retry, a stuck workflow instead of an alert. Rule taught: check the impossible case when not checking costs a stuck system.
- Unknown status (you chose alert; Claude laid out fail-500 / alert / guess-OPEN): Stripe treats adding an enum value as backward-compatible, so a new status can arrive unannounced. Guessing would have code act on a word it hasn't read; a 500 loses the event after Stripe's ~3 days of retries.
- Who: you (two endpoints, cross-alert accepted, allowlist, alert on unknown status, MISMATCH for currency); Claude (the cycle, the silent-misconfiguration cost and the cross-alert, the currency facts).

**S-22.13 A money step wallet-service refuses for good waits for an operator. The hold, release or forfeit coming back non-retryable (`DisputeHoldMismatch`, `DisputeHoldNotFound`, `DisputeHoldConflict`) means the two services disagree about the money. The workflow alerts and waits, alerting daily, until `ops` retries the step once the data is fixed (`POST /v1/disputes/{id}/money-step-retry`) or skips it as settled by hand (`.../money-step-skip`); a skip lets the dispute carry on without that step, and its closing alert says a human settled the money.** (Build session, 2026-11-23.)
- Why (you): "Consistency errors are always supposed to have human intervention." You first asked whether it can happen at all. Claude: not in the normal flow; the Top-up row becomes FUNDED only after FundWallet answered COMPLETED, so it takes a bug, a hand edit or a bad data repair.
- Rejected (Claude offered them neutrally): failing the run (the record stays OPEN with nothing held until another webhook starts a fresh run, maybe never); skipping the hold and carrying on automatically (the whole amount becomes shortfall without anyone deciding).
- Extended by Claude to the release and the forfeit: the same disagreement, the same reasoning. Same shape as the broken refund (S-21.14): Updates, not Signals, so a decision with nothing held is refused (409) and the call returns once taken.
- Cost: two `ops` endpoints, an authz action (`DECIDE_DISPUTE_MONEY_STEP`, the `ops` gate) and a workflow that can wait indefinitely. A skip isn't stored on the record: a fresh run on a still-open dispute would try the step again (only after retention or a dead run).
- Who: you (human intervention); Claude (the shape, extending it to release and forfeit).
- Interview: *"Two services disagree about the same money. What does your workflow do?"*
- Interview: *"Two parts of your service need the same webhook. How do you route it without coupling them?"*

Deferred (documented, not built): debt and collections (S-22.3), dispute fees, submitting evidence by API, the `funds_*` and `updated` subscriptions (S-22.7), moving money back on a late win (S-22.5), a Wallet freeze/close use case.

---

## S-23. Ops endpoints: separated and gated at the edge (2026-11-23)

Not tied to an issue: you asked, before #55's design, whether the `ops`-only operations were authorized properly. They were gated by the `ops` realm role inside each use case (ADR-0010), and nothing else.

**S-23.1 Every `ops` endpoint lives under `/v1/ops/`, and the platform's filter chain refuses a caller without the `ops` realm role there, before any controller runs. The use case's policy keeps checking the same role. ADR-0010 amended.**
- Why (you): the operation-level and resource-level checks should both exist; "separate the endpoints cleanly" for now. Claude: one path rule covers every future ops endpoint without anyone remembering to add it, so an ops use case that forgets its `enforce` call is still guarded; the policy still guards an endpoint mounted outside the prefix. ~~The prefix also lets the M4 gateway keep ops traffic off the public route.~~ (S-40.8: it goes through the public gateway, which checks the role too.)
- Rejected: `@PreAuthorize` per endpoint now (Claude: an annotation can be forgotten unless an ArchUnit rule forces it; worth it only with per-operation permissions, S-23.3); a hand-written filter or `HandlerInterceptor` (you suggested one; Claude: Spring Security already is that filter chain, so a custom one reimplements it).
- The edge's refusal is audited like a policy Deny (action `OPS_PATH`, reason, Customer ID): ADR-0010 audits every Deny.
- Cost: four paths changed (nothing released, no clients), one `OpsGate` bean per service with ops endpoints.
- Who: you (separate now, the two layers); Claude (the prefix, one path rule, auditing the edge).
- Interview: *"How do you make sure a new admin endpoint can't ship unprotected?"*

**S-23.2 The edge answers the service's own code, the same one its policies use: `PAYMENT_OPS_ONLY` for payment-service. Each service with ops endpoints declares an `OpsGate` bean naming its code (a Java constant, `Ops.PAYMENT_DENIED`); a service without one answers the platform's `ACCESS_DENIED`. There is one `ops` role for every service; only the code is per context.**
- Why (you, option B): keeps row 0.31 (codes are prefixed by their context, ADR-0012). Claude first renamed it to `OPS_ONLY` without noticing 0.31, then stopped and asked.
- Rejected: one platform code `OPS_ONLY` (overturns 0.31; ADR-0012's platform list would grow); the edge answering the generic `ACCESS_DENIED` while the policy keeps `PAYMENT_OPS_ONLY` (callers would practically never see the specific code). A YAML property for the code: the string would be written twice.
- You asked whether this means a separate ops role per service: no, only the code differs.
- Who: you (B); Claude (bean, not property).

**S-23.3 Deferred: permissions grouped into roles. When an admin side arrives (support reads any Customer's data, finance moves money), policies check permissions named by reach (`transfer:read:own`, `transfer:read:any`, `topup:settle`), not role names; roles become bundles of permissions, mapped in `libs/platform`, not in Keycloak; endpoints get `@PreAuthorize` with an ArchUnit rule that none is missing. The token keeps carrying realm roles only.**
- Why (you proposed "scopes" grouped into roles, operation-level plus resource-level checks): right layering. Claude: these are permissions, not OAuth scopes (a scope limits what a client app may do on a user's behalf); `:own` vs `:any` is where the two layers meet (`:own` → the policy checks ownership, `:any` → it skips it and the Permit is audited); the map in code keeps ADR-0010's "rules reviewable and tested in one place" and avoids stale permissions in a token.
- Why not now (you): "a full set of roles can wait"; today customers only touch their own resources and `ops` has four write actions, so roles barely overlap.
- Prepared seam (Claude): every ops check goes through `Ops` in the `authz` package, so the switch changes only that package.
- Also deferred: MFA for `ops` accounts, four-eyes approval for manual money steps, a durable (queryable) audit trail instead of logs, admin read APIs and an admin client.
- Interview: *"Roles vs scopes vs permissions: what's the difference, and where does each live?"*

---

## S-24. Daily reconciliation with Stripe (#55, 2026-11-24)

Refines S-16.17. Claude first asked the questions without the background; you said you didn't understand their context, so Claude taught what reconciliation is for (two systems record the same money; compare line by line; a human acts) with a table of what each mismatch means, then asked one question at a time.

**S-24.1 Every kind of Stripe money movement is checked: charges, refunds (and refund failures) and dispute movements (the withdrawal, and the reinstatement on a win).**
- Why (you): all three. Claude: S-21.6 already names #55 as the backstop for a `refund.failed` after the 30-day watch, so charges alone would leave that hole; refunds also catch a refund made by hand in the dashboard, disputes a chargeback whose webhook never arrived.
- Cost (Claude): refund and dispute lines name `re_`/`dp_`, not `pi_`; Stripe's `expand` returns the linked object in the same call. Two more line kinds to recognise (refund failure, dispute reinstatement).
- Who: you.

**S-24.2 Each Top-up state implies what Stripe should show: nothing (CREATED, REFUSED, FAILED, AWAITING_PAYMENT, CANCELLED); a charge (PAID, FUNDED); a charge and maybe a refund (REFUNDING); a charge and a refund (REFUNDED); a charge, a refund and a refund failure, or only the charge if Stripe refused (REFUND_FAILED); a charge plus whatever refund lines exist (REFUND_NEEDS_ATTENTION, REFUNDED_MANUALLY: the human's payment happened outside Stripe and can't be checked); a charge and a dispute withdrawal (DISPUTED).**
- Your first grouping sorted by whether the Customer ended up out of pocket (REFUNDED with "paid nothing"); Claude corrected the lens: the check compares Stripe's lines, and a refund adds a line, it doesn't erase the charge.
- Who: you (the groups), Claude (the correction).

**S-24.3 Each Stripe line is matched, by its own id, to the record that owns the movement: a charge to the Top-up (`pi_`), a refund or refund failure to the Top-up's refund (`top_up.refund_id`, `re_`), a dispute movement to the Dispute row (`dp_`). Disputes are compared with our Dispute records, never the Top-up's state.**
- Why (you): the common dispute is on a FUNDED Top-up (#54 keeps it FUNDED and records the Dispute apart), so the Top-up's state would look normal. Claude: an INQUIRY moves no money, so expect no line; OPEN/LOST expect a withdrawal; WON also expects the reinstatement. No new columns: #53 and #54 already store the ids.
- Who: you (Dispute records), Claude (the general rule).

**S-24.4 Fixed days, both directions, look-ups by id, a lag. Stripe → us: Stripe's lines for the day, each looked up in our tables by id with no date filter. Us → Stripe: our records of the day that should have a Stripe line, each looked up at Stripe by id. The run starts 02:00 for the day that ended at midnight, and each night checks the last two days. A record still in a moving state (AWAITING_PAYMENT, PAID, REFUNDING) is reported as in flight, not as a mismatch; still stuck on the second look, it is one.**
- Rejected: a rolling "now − 24 h" window (you proposed it): any window has an edge, it only moves to the run time; a window that depends on now can't be re-run to the same report (the acceptance criterion); a missed night silently skips a day. Stripe's list alone driving the check (your first instinct, "Stripe is the source of truth"): it is the truth about card money but can't show a record it never saw, such as a FUNDED Top-up with no charge.
- How direction 2 looks up Stripe (one call per record, or Stripe's lines for a wider window) is a build choice, recorded in I-26.
- Who: Claude (both directions by id, the lag, the second look), after you asked for the actual answer.
- Interview: *"Two systems cut a day at different instants. How does your reconciliation not raise false alarms at midnight?"*

**S-24.5 M3 absorbs Stripe's fee: the Wallet is credited the full amount the card paid. The check compares the gross amount and the charge's own currency (what we asked Stripe to charge), never net or settlement-currency figures; the day's fees appear in the report as a total, for information only.**
- How it came up (you): asked whether we credit the net, then reasoned that a wallet stores money, so crediting less than was paid, and a fee again on pay-out, would make moving money through FlowPay a guaranteed loss. Nothing in the log had decided it; the code already credited the full amount.
- Taught (Claude): real wallets absorb (earned back through interchange, float, FX, paid plans), surcharge on top and show it before paying (your OpenRouter example), or steer users to cheaper rails (bank/UPI). Crediting the net is the worst option for a store of money.
- Deferred, design known: surcharge on top (a fee quote, charged ≠ credited amounts on the Top-up, a fee-revenue Ledger Account). Finance depth on the same patterns (S-16.18).
- Why gross: the Top-up knows only what the card was asked to pay; Stripe sets the fee, so comparing net would flag every payment, and settlement-currency figures would flag exchange rates on an account that doesn't settle in INR.
- Who: you (absorb, gross), Claude (charge currency, fees as information).
- Interview: *"Who pays the card fee on a wallet top-up, and why didn't you build it?"*

**S-24.6 The report is rows in a table, one per mismatch, with a natural key (day, the Stripe or our id, kind of mismatch) under a unique index. A run inserts what it finds (do nothing on conflict), leaves what is still found, and marks CLEARED (with when) a stored row it no longer finds. CLEARED (by the job: we and Stripe agree now) differs from RESOLVED (by a human, with a note; S-11.11). Clearing happens once, at the end, only after the whole day was compared; a per-day run record (day, started, finished, counts) says whether a day was checked.**
- Why (you): a table; on a re-run, keep what is in both, insert what's new, mark resolved what's gone, because overwriting loses the trail. Claude: the unique index makes duplicates impossible rather than avoided (as with idempotency keys); two words so a human can tell "fixed itself" from "someone handled it"; a crashed run never saw the second half of the day, so clearing earlier would clear rows it never reached.
- Rejected: files in S3 through LocalStack (you raised it): the report is worked item by item, which files can't do (status, queries like "open mismatches older than 3 days"), re-runs would overwrite or need hand-diffed versions, and it adds infrastructure for less than Postgres gives. An export can come later.
- Who: you (table, the diff rule), Claude (natural key, CLEARED vs RESOLVED, clear at the end, run record).

**S-24.7 Failures: Stripe's list is read a page per activity, so a failure retries that page with Temporal's backoff, not the whole day. A day still failing after its retries alerts a human. A worker that is down needs nothing: the Schedule fires on the server and the run waits in its task queue; the Schedule's catch-up window covers a missed firing. A dead man's switch: a metric with the age of the newest finished day, and an alert when it is too old, so a job that never starts is noticed too.**
- Why (you): retry with backoff, then alert a human. Claude: the dangerous case is silence, not failure; a job that never runs raises nothing, and the run record already has the fact the switch needs.
- Who: you (retry, alert), Claude (page activities, the dead man's switch).
- Interview: *"Your nightly job stopped running three weeks ago. How would you have known?"*

**S-24.8 A day is an Indian calendar day (Asia/Kolkata): its window is IST midnight to midnight, converted to UTC instants for the comparison; timestamps stay UTC in the database (I-2.4). The zone is configuration, not code.**
- Why (you): ops reads the report; UTC is simpler for the system, IST for the people. Claude: India has no daylight saving, so every day is exactly 24 hours (no 23- or 25-hour days to handle); with the zone in config the code stays general.
- Who: you (IST), Claude (zone in config).

## S-25. Card top-ups end to end (#56, 2026-11-25)

Refines S-16.19's last slice. Before asking, Claude checked the code: no trace context crosses Temporal (no tracing interceptor), Bruno's Money folder can't fund a Wallet since #50 deleted the dev endpoint (I-20.13), and the payment window is the S-20.3 constant. One question at a time; you said "no idea" on the first, so Claude taught tracing through Temporal before you answered.

**S-25.1 A top-up is one trace made of short spans, not one span for the whole workflow. Temporal's tracing interceptors (client and worker; the Java SDK's OpenTracing module bridged to our OTel through OTel's OpenTracing shim, exact modules checked at build) carry the context in workflow and activity headers, so `POST /v1/top-ups` is the root and `RunWorkflow`, each activity (wallet-service's included) and the Funding notification are spans under it.**
- Why (you): register a trace with the workflow, activities as individual spans. Claude's correction: a span is exported only when it ends, and the workflow lives up to 5 minutes for the payment and 30 days for the refund watch, so a workflow-long span would show nothing for weeks and die with the worker's memory. Short spans for work that happened, one trace id.
- Interview: *"How do you trace a request through a workflow that runs for 30 days?"*
- Who: you (activities as spans), Claude (no long span, the interceptors).

**S-25.2 Stripe's webhook keeps its own trace (Stripe sends no `traceparent`), and its span carries a span link to the top-up's trace. Both traces carry `flowpay.top_up.id` as the search key (as S-15.4). `FundWallet` lands in the top-up's trace, because the workflow's main code schedules it, not the signal handler.**
- Why (you): the webhook belongs to the top-up logically, so the traces should be linked; a link is exactly "caused by, not a child of". Claude: the link goes webhook → top-up (a link is set when a span starts, and only the top-up's trace exists then); the attribute is still needed, because a link helps you move between traces once you have one, but you search by top-up id.
- Rejected: leaving the webhook unconnected; finding it by attribute only (no navigation).
- Who: you (link), Claude (direction, attribute kept).

**S-25.3 The top-up's trace context is stored in a side table `top_up_trace(top_up_id, traceparent)` in payment-service, written with the Top-up; the webhook reads it by primary key to build the link.**
- Why (you): telemetry is operational metadata, not a fact about the Top-up, so not a column on a business table. Claude first argued for a column (the webhook already reads the row; "like the outbox"), and conceded: the outbox is an infrastructure table, not a business one.
- Rejected: a column on `top_up` (mixes concerns); the PaymentIntent's Stripe `metadata` (sends internal trace ids to a third party, and refund/dispute events carry other objects); a workflow Query (a call to Temporal per webhook).
- Cost: one table and migration, one extra primary-key read per webhook.
- Who: you.

**S-25.4 CI's end-to-end test runs everything real except Stripe: payment-service and wallet-service as containers from our Dockerfile, a real Temporal server, Postgres, Kafka, Keycloak and notification-service, started by Testcontainers from a new `e2e` Gradle module. Stripe is faked at HTTP: the real Stripe SDK and `StripePaymentGateway` call WireMock, whose stubs come from real test-mode responses recorded once. WireMock sends no webhooks: the test builds the event, signs it as Stripe does (HMAC-SHA256 of `timestamp.payload` with a test `whsec_`), and posts it, so it controls the timing. CI proves our system works together; Bruno against real Stripe test mode proves Stripe behaves as CI's fixtures assume.**
- Why (you): the SDK with WireMock, the rest real. Claude taught WireMock: programmable stubs, request verification (one refund, its idempotency key), scenarios for state changes (processing → succeeded on re-fetch). A fake at the `PaymentGateway` interface would skip our parameter mapping, headers and error mapping, which are exactly what per-service tests don't reach.
- Rejected: `stripe-mock` (stateless, can't move a PaymentIntent through states); the in-memory Temporal test server (one JVM; two service containers need a networked server, and cross-process time skipping is driven by hand by the client and not trusted).
- Cost: our stubs encode our beliefs about Stripe (mitigated by recording, checked by Bruno); a few more CI minutes.
- Who: you (WireMock, rest real), Claude (containers, `e2e` module, recorded fixtures, test-signed webhooks).

**S-25.5 The payment window is workflow input, taken from the payment-service property `flowpay.payment.top-up.payment-window` when the POST starts the workflow: default 5 minutes in code, about 15 s in the `local`/`e2e` profiles. The properties class is `@Validated` with a 10 s floor; outside `local`/`e2e` anything under 5 minutes refuses to start; the service logs the window it starts with. A workflow whose history has no window (started before the change) replays with 5 minutes. Supersedes S-20.3.**
- Why (Claude, options A/B; you chose B): a real Temporal server can't skip time, and waiting 5 minutes per run is too slow for a folder that must rerun green; the timeout path should still run live with real containers, SDK and re-fetch. It must be input, not config read in workflow code, so replay stays deterministic (S-20.3's own "revisit" note).
- You: only from config, never from the request, because a request must not set the system's parameters; it carries only what the Customer decides (amount, currency). Yes to the production floor.
- Rejected: leaving the timeout to `TopUpWorkflowTest` only (the timeout path never runs live; the issue's scope listed it).
- Cost: tests run a value production never uses (same logic); the workflow input changes, so replay histories must cover a missing field.
- Interview: *"Your test environment needs a shorter timeout. How do you change it without breaking determinism or letting a misconfigured prod cancel real payments?"*
- Who: you (B, config only, the floor), Claude (input not config, bounds, null fallback).

**S-25.6 The declined-card scenario is: decline, then retry with a good card on the same PaymentIntent, then success. After the decline nothing changes on our side (Top-up still awaiting payment, Funding PENDING, balance unchanged, same PaymentIntent and `client_secret`); after the retry the Funding is COMPLETED exactly once, one Activity item, one Notification. A second scenario: decline, no retry, timeout, Top-up CANCELLED, Funding CANCELLED (cheap now with S-25.5).**
- Why (you): what a Customer does after a decline is retry. Claude: the Customer confirms with Stripe directly and we don't subscribe to `payment_failed` (S-16), so the decline is invisible to us; only Bruno against real Stripe tests the decline itself, while the e2e test proves one PaymentIntent, one Funding, no double credit.
- Who: you (retry succeeds), Claude (the assertions, the timeout scenario).

**S-25.7 Bruno's M2 Money folder funds A and C through real top-ups. In `local` and `e2e` the REGULAR tier's limits are smaller, set by a Flyway migration in a separate location that only those profiles add, sized so C reaches the Balance Cap within one run (S-15.2's cap check stays, skipped once C is full). The service refuses to start with that location outside `local`/`e2e`. Production migrations are untouched. Exact numbers at build (I-27).**
- How it came up (Claude): production numbers (cap ₹2,00,000, Funding Maximum ₹50,000, Funding Limit ₹1,00,000 per 24 h) make the cap unreachable in one day. You asked whether M3 changed the cap code, since it worked in M2: it did (#50: Open Funding checks the cap, PENDING Fundings reserve cap space, Funding Maximum and Limit), which is a reason for the live check, not against it.
- Rejected: shifting time (you raised it; the window is Postgres `now()` and stored timestamps, so it means faking the database clock: test hacks inside the system); filling C by Transfers from A and B (uses up A's Outflow Limit, breaks reruns); dropping the live cap check.
- Why: same rule as S-25.5: same logic, smaller values outside production; limits are data, so the change is data.
- Who: you (agreed), Claude (the mechanism, the guard).

**S-25.8 Open, checked first at build: `request_three_d_secure=any` (S-16.15) may make Stripe test mode demand a 3DS challenge even for plain test cards, which Bruno can't complete headlessly. If so, it comes back as a question; not decided here.**
- Who: Claude.
- Answer (2026-11-25, first Bruno run): **yes, it does.** I-27.1 had settled it the other way from the docs, wrongly. Decided in S-26.1.

## S-26. 3-D Secure policy (Bruno run against Stripe test mode, 2026-11-25)

**S-26.1 Top-ups request 3-D Secure with `request_three_d_secure=automatic` (Stripe's default, sent explicitly so the choice is visible and tested), not `any`. Stripe then asks for 3DS when the card network, the issuer, a regulation (SCA in Europe, RBI's additional-factor rule for Indian cards) or a Radar rule requires it. Supersedes the 3DS sentence of S-16.15.**
- How it came up: the first Bruno run's `pm_card_visa` payment came back `requires_action` (Stripe dashboard: "3D Secure attempt incomplete"). With `any` on the PaymentIntent, Stripe challenges even the plain `4242` card; the docs' "unenrolled… won't be prompted" line (I-27.1) is about **Radar rules**, not the API parameter. No browser in Bruno, so nobody answered, and the 1-minute payment window cancelled the Top-up, its Funding and the PaymentIntent (that part worked as designed). The test account is US, so not an India rule. CI never saw it: WireMock stands in for Stripe.
- Why: the project doesn't need the extra fraud liability protection, and `automatic` is what most card businesses run. For FlowPay's real customers (Indian cards, INR), RBI already requires the extra factor, which Stripe applies under `automatic` too, so the two settings behave almost the same; the difference is mostly foreign and test cards. Less friction for honest customers, and Bruno's Top-ups and Money folders run unattended again.
- Rejected: keep `any` and confirm every Bruno payment by hand through `3ds-check.html` (Money fills C with several top-ups: a person on every run); `automatic` only in `local`/`e2e`, `any` elsewhere (money behaviour differing by profile, and local runs would no longer test the production setting); Bruno driving Stripe's test challenge page itself (undocumented Stripe internals, brittle).
- Cost: **liability shift is lost on payments that skip 3DS.** When an authenticated payment turns out to be a stolen card, the issuing bank pays the fraud chargeback; unauthenticated, FlowPay does. A wallet is a classic stolen-card cash-out route (top up, then send by P2P), so more fraud disputes would reach the Dispute workflow (S-16.15) as losses. Limits that remain: ₹100 minimum, Funding Maximum per top-up, Funding Limit, Balance Cap, Outflow Limit. Known mitigation, not built: a Radar rule requesting 3DS when Radar's risk level is elevated keeps the shift on the risky payments.
- Who: you (Claude laid out the three options and the cost).
- Interview: *"Do you force 3-D Secure?"* → no, `automatic`: regulation and issuers decide, plus Radar for risky payments; say what forcing it buys (liability shift on every payment) and what it costs (friction, conversion). *"What did testing against the real provider catch that your CI didn't?"* → this: a stub can only check that we send a parameter, never what the provider does with it.

## S-27. Where the webhook's span link lives (Bruno run, Grafana, 2026-11-25)

**S-27.1 The webhook's span link to the top-up's trace, and its `flowpay.top_up.id` tag, go on the request's root span (`http post /webhooks/stripe`), not on whichever span is current when the handler runs. Refines S-25.2.**
- How it came up: in Grafana the webhook trace's root span showed no link. Tempo had it on Spring Security's `secured request` child, the current span inside the controller, so Bruno's folder 4 passed (it checks every span) while a person looking at the trace found nothing.
- Why: the root span is what someone opens first in Grafana; a link they can't find doesn't do its job, which is navigation (S-25.2).
- Rejected: leaving it (tests green, people miss it); tagging in a servlet filter or the controller (the top-up id is only known once the use case has routed the event).
- Open, not changed: `started()` still tags the `POST /v1/top-ups` trace's current span (`secured request`) and stores that span's `traceparent`, and wallet-service's `flowpay.transfer.id` works the same way. Search by attribute finds them either way; only the span a person lands on differs.
- Who: you (move it), Claude (spotted it, the mechanism).

**S-27.2 Activity's Cancelled-Funding rule (S-18.11) is checked in Bruno's Top-ups folder 3, next to the top-up it times out, not in Money folder 5.**
- How it came up: walking Money folder 5, its docs promised Funding behaviour that no request checked, and claimed Top-ups makes a DECLINED Funding for A (it doesn't: only a refused top-up does, and only C has one). `Top-ups/1-a-pays/07` already checked the COMPLETED Funding.
- Decided: Top-ups 3 gains "Hidden from Activity" (the cancelled top-up is absent from the default first page, where it would be as A's newest) and "Activity with include=cancelled" (listed, FUNDING, IN, CANCELLED). Money folder 5's docs point there; its stale "the Funding" counts are fixed.
- Rejected: checks in Money folder 5 that read Top-ups' variables (they'd need to skip when Top-ups didn't run in the same Bruno session, and the item drifts off the page with every Money rerun).
- Who: you (add the checks), Claude (spotted the gap, where they go).

**S-27.3 S-25.4 stands: WireMock in CI, Stripe test mode by hand in Bruno. Reaffirmed after the `any` stub agreed with code that real test mode proved wrong.**
- Why: CI against test mode needs a Stripe CLI session forwarding webhooks, account keys in every run (none for fork PRs), one shared account's state, and Stripe's uptime; WireMock's request log also answers "cancelled once". The 3DS challenge needs a browser either way.
- The cost, accepted: hand-written stubs encode what we believe Stripe does, so they can't catch us being wrong about it; Bruno against test mode is what does, before a milestone merges or when what we send Stripe changes.
- Deferred: a nightly or manual CI job against test mode (`stripe listen`, repo secrets); comparing the stubs to real test-mode responses (row 0.35). The frontend will exercise real Stripe.js too.
- Who: you ("we would know better when we build frontend"), Claude (the split).

## S-28. Roadmap after M3 (2026-11-26)

**S-28.1 Next, in order: fine-grained authorization → API gateway with resilience → pay-outs → maybe AML / risk scoring. Tentative ("we will see"). Supersedes S-10.1's order after M3.**
- Why authz first: the admin/ops surface (manual settlement, dispute holds, approving held pay-outs) needs real permissions before it grows. Today it is a coarse `hasRole(ops)` gate (S-23); permissions-into-roles was deferred (S-23.3). It also decides what the gateway checks at the edge versus what each service checks.
- Gateway: needed whatever else is built. It brings resilience with it: rate limiting at the edge, plus timeouts/retries/circuit breakers chosen per synchronous call. Temporal activities already retry with backoff, so a breaker there has to be justified, not added by default (Claude's caution).
- Pay-outs: the last big money-movement piece, and harder than pay-ins: reserve first, a pay-out can't be refunded, `payout.failed` can arrive after `paid`, Connect account lifecycle, fraud holds released by a human.
- AML is "maybe": calling a model is weak engineering signal (you). Claude's reframe: the signal is the risk pipeline (live per-user features, rules plus a score in the money path with a latency budget and a fail-open/closed choice, shadow mode, a review queue), not the model. Undecided.
- Process: before each milestone you research the topic first; Claude brings in sourced material through web search. Authz design starts in its own session.
- Rejected for now: Pots (still shelved, S-16.1); the small features (Handle change, payment links, recurring payments, Customer reports) stay after these.
- Who: you (order, AML doubt), Claude (dependencies: authz blocks admin and pay-out approvals).
- Src: scope discussion 2026-11-26.
- Amended 2026-11-26: the authz design session (S-29) found no need for a permission layer; "needs real permissions" became a separate admin role plus a reporting service (S-29.7).
- Amended 2026-12-28: pay-outs (S-28.2) and AML / risk scoring (S-28.3) are out of scope.

**S-28.2 Pay-outs are out of scope: FlowPay won't build them. The order is now Angular frontend → deploy-readiness review → Caddy and deployment. (2026-12-28)**
- Why (you): bad return on the effort. Pay-outs are quite a bit harder than pay-ins just to integrate, and give no new resume point to explain.
- Why (Claude): top-up already shows the skills behind them (a long-running Temporal workflow, a call with an unknown outcome, late webhooks, safe undo, reconciliation). The rest is mostly Stripe Connect onboarding: integration work, not engineering.
- Rejected: building them now (a milestone of its own that delays the frontend and deployment, and reopens reconciliation, admin totals, notifications and gateway limits).
- Cost: money can enter FlowPay and move between Wallets, but never leave. The one new idea, reserve first and then send, is explained but not shown in code.
- Who: you, Claude agreeing.
- Interview: *"Why is there no pay-out?"* → left out on purpose. It reuses the patterns top-up already proves. The real difference is that you reserve the money before sending it, and the bank can still reject it after it's marked paid, so the reservation has to be reversible.

**S-28.3 AML / risk scoring is out of scope: FlowPay won't build it. (2026-12-28)**
- Why (you): it might add machine learning as a talking point, but the scope is far too broad for a personal project.
- Why (Claude): a model needs realistic fraud data, which FlowPay doesn't have. The real engineering is the pipeline around the model (S-28.1), which is a project of its own.
- Rejected: building it as the "maybe" milestone of S-28.1.
- Cost: no machine learning in the project, and nothing looks for suspicious patterns across payments.
- Who: you, Claude agreeing.

## S-29. Admin role and the reporting service (authz design session, 2026-11-26)

**S-29.1 `admin` is a realm role beside `ops`, not above it: their work doesn't overlap and neither inherits from the other. `ops` does money operations (manual settlement, refund retries, dispute money steps); `admin` only reads dashboards.**
- Why: least privilege and separation of duties. The person reading metrics shouldn't be able to move money.
- Rejected: `admin` as the parent of `ops`, which would inherit the money actions; `admin` managing `ops`/`admin` users through Keycloak's Admin REST API. That second one is privilege escalation: an admin could create more admins or give itself `ops`, and the service would need a Keycloak `manage-users` credential worth stealing. Keycloak 26.2's fine-grained admin permissions (V2) could scope it, but nothing needs it.
- Who: you (Claude raised the escalation problem).

**S-29.2 Staff accounts (`admin`, `ops`) exist only through the Keycloak realm config. No API creates them or grants their roles.**
- Who: you ("by DB migration or Keycloak config"; Claude: users live in Keycloak, so it's the realm config).

**S-29.3 Admins see only daily totals (pay-ins, pay-outs once built, Transfer volume) and counts (Wallets; disputes opened, open, resolved). No rows, no personal data, no Notifications.**
- Why: an aggregate fine enough to cover a single item *is* that item (re-identification). Daily granularity blocks the casual cases. A live total leaks each event as its delta, so the dashboard is not real-time.
- Interview: *"Isn't an aggregate always safe?"* → no: a small bucket is one row, and a live counter's delta is one event; the usual defences are fixed granularity, minimum bucket sizes, and no free-form filters.
- Who: you (daily only), Claude (re-identification, real-time leak).

**S-29.4 Admin data comes from a new reporting service. It consumes Kafka events continuously into its own projections and serves JSON under `/v1/admin/…`, tested in Bruno; no UI.**
- Why: dashboards never touch production tables; this is the OLTP/OLAP split, with a CQRS read model built from the outbox events we already publish. The response's shape is the access control: a field that isn't stored can't be shown.
- Rejected: (A) per-service admin endpoints over production tables; (C) Grafana over a read replica, which moves authz into DB grants and Grafana, outside `platform.authz`; a stored allowlist of tables and fields (it can't express "sum, never rows", it would span every service's database against ADR-0005, and it grows into a query engine with column filtering); replaying Kafka on each page load (retention would quietly shrink "all-time" totals, and every load would rescan all history).
- Interview: *"Why not just query the main database?"* → production schema and load stay private to their services, the reporting store holds no personal data, and its contract is the events.
- Who: you (B, JSON in Bruno), Claude (the three shapes, consume continuously, replay only to rebuild).

**S-29.5 Minimise at ingestion: the consumer's DTOs list only the fields used (event id, amount, currency, event time); `@JsonIgnoreProperties(ignoreUnknown = true)` makes the drop explicit; payloads are never logged.**
- Why: the bigger risk isn't the admin, it's the reporting service's own database and logs. Transfer events carry both Customer IDs, Handles and the note; none of that is stored.
- Who: you (drop fields at deserialization), Claude (store a day, not a timestamp, later a 15-minute slot by S-29.18; the annotation, since a bare `ObjectMapper` fails on unknown fields).

**S-29.6 Flows are fact tables: one row per event (`event_id` PK, IST `day` (now a 15-minute `slot`, S-29.18), amount, currency), aggregated with `GROUP BY day` when queried. Stocks are one row per entity whose status only moves forward. `day` comes from the event's `occurred_at` (`ce_time`), not from when it was consumed.**
- Why: the primary key is the dedup, so no separate inbox table; late or replayed events land on the right day; a bug in a metric is fixed by changing a query, not by rebuilding. At our volume `GROUP BY` costs nothing.
- Rejected: pre-aggregated daily rows plus an `event_id` inbox (two tables to keep in step, past days updated by late events, and the inbox grows with events anyway). Your first idea, an `event_id` on the aggregate row, doesn't work: a daily row sums many events.
- Cost: with the broker's default retention (no override in `infra/`, probably 7 days), a rebuild by replay only reaches back that far; the fact table is the durable copy.
- Interview: *"Did you build Kafka Streams?"* → the same job (filter, keep state, answer queries), but Streams aggregates as events arrive in RocksDB stores with exactly-once; we land minimal facts in Postgres and aggregate at query time (ELT-style). Streams is the answer for continuous low-latency results or volumes too big for query-time aggregation.
- Who: you (fact table), Claude (stocks, event time, the comparison).
- Amended 2026-11-26 (you, building #66): **reporting-service keeps the platform `inbox` table after all.** "No separate inbox table" missed that `libs/platform`'s `EventDispatcher` always records each event in the `Inbox`, in the handler's transaction, and that the same class also skips unhandled types (ADR-0011), sends bad headers or payloads straight to the DLT, routes by type and version, and validates. Reporting uses the dispatcher as every consumer does; the fact tables' `event_id` PK and the stocks' idempotent writes stay, as the natural key and a second guard, not as the dedup.
  - Why: repeating the dispatcher's logic in one service is worse than one extra table, which the platform already migrates the shape of, purges (`flowpay.inbox.retention`) and tests.
  - Rejected: a plain `@KafkaListener` relying on the fact PKs (rewrites skipping, DLT and validation); an opt-out of the inbox in the dispatcher (a mode in the shared library where a handler's idempotency is on trust, for every service, to save one table in one).
  - Cost: two dedups for the facts, one insert more per event.
  - Interview: *"Isn't the inbox redundant when the PK already dedups?"* → for these tables, yes; it's the price of using the shared consumer as it is, and it guarantees the stock handlers' idempotency instead of trusting each one.

**S-29.7 No permission layer, no policy engine, no ReBAC. FlowPay keeps coarse realm roles plus ownership and status policies in `platform.authz`. Each `Action` already is a permission, and its policy holds the "own" logic.**
- Why: when a role owns its endpoints exclusively, "is admin?" is the permission check; the fine-grained part of this milestone lives in the data's shape (S-29.3 to S-29.6), not in the policy.
- When to revisit: a role→permission mapping (`Map<Role, Set<Action>>`, no endpoint changes, so cheap to add later) once roles reach the *same* resource at different scope (`transfer:view:own` vs `:any`, e.g. support opening any Customer's Transfer), roles overlap, or roles must change without a deploy. ReBAC (OpenFGA, SpiceDB) is a separate axis, for access that follows relationships: joint wallets, a business account's employees.
- Interview: *"Where's the fine-grained authz?"* → we looked for it and didn't need it; say which triggers would change that and why deferring is cheap here.
- Who: agreed (your rule of thumb, Claude's refinements).
- Src: Zanzibar (USENIX ATC 2019), OpenFGA conditions and contextual tuples docs, Cedar (arXiv 2403.04651).

**S-29.8 payment-service gets an outbox (the `libs/platform` one) and its own Debezium connector, and publishes disputes only: `DisputeOpened`, `DisputeWon`, `DisputeLost`, one event per meaning, payload `{disputeId, amount, currency}`, on `flowpay.payment.dispute` keyed by dispute id. Each is written in the transaction that records that status.**
- Why: dispute counts can't come from wallet-service's `DisputeHold*` events, which fire only for a hold that moved money (`holdsMoney()`), so a dispute on a Funding already spent (₹0 hold) would be missing. One event per meaning, as in S-20: consumers switch on the type and never read a `from → to` pair.
- Decided with it: no inquiry or dropped events (inquiries aren't disputes for the dashboard). `DisputeOpened` fires when a record becomes OPEN, either new or from INQUIRY. A late win (LOST → WON) is a second `DisputeWon` that moves the stock row forward: still one resolved dispute. Counts are per dispute, never per event. `disputeId` is Stripe's `dp_…`, the record's only id, opaque to consumers. The mapper needs a name other than `DisputeEvents`, which is already the webhook port.
- Rejected: refund and Top-up events (in FlowPay a refund compensates a Top-up whose Funding never completed, so `FundingCompleted` already is net pay-ins; a refund total is an `ops` signal and broken refunds already alert); Funding, Top-up or Customer ids in the payload (no consumer, and less to expose).
- Who: you (events, payload, scope), Claude (the plumbing, the ₹0-hold gap).
- Amended 2026-11-26 (you, building #65): **keyed by the disputed Top-up's id, not the dispute id.** The outbox key is a `uuid` (Debezium sends it as the Kafka key and `ce_subject`); `dp_…` is text. A dispute belongs to one Top-up, so its events still share a partition and stay in order; two disputes on one Top-up just interleave. The Top-up id is in the key and `ce_subject` only, never the payload.
  - Rejected: a text `aggregate_id` in `libs/platform` (the textbook key, but it changes the shared outbox and wallet's and kyc's migrations for a key no consumer reads); a v5 UUID derived from `dp_…` (correct and opaque, but an indirection to explain).
  - Your first reason, "unique, so easy to deduplicate", doesn't hold: a Top-up can have several disputes, and a key decides the partition (ordering), never dedup. Dedup is `ce_id` (S-29.6) and the forward-only upsert (S-29.13). A unique-per-event key would lose the ordering.
  - Interview: *"Why not key by the dispute?"* → that's the ideal; the Top-up gives the same per-dispute ordering without changing the shared outbox. Switch if a consumer ever needs per-dispute compaction or the outbox key becomes text anyway.
- Amended 2026-11-26 (you): **a dispute first seen WON publishes `DisputeWon` only.** No Opened is made up for a step we never saw; reporting creates the row at WON (#68 already requires Won-before-Opened to work). Rejected: emitting both; publishing nothing.

**S-29.9 No support tickets.** It would be a whole new feature; scope stays on the dashboards. If it ever comes back: tickets are free text, so treat them as sensitive by default and redact on the way in, rather than trusting people not to paste card numbers.
- Who: you.

**S-29.10 No small-bucket suppression, and daily buckets only.** A day with one transfer shows that transfer's amount, and we accept it: admins exist only through realm config (S-29.2), so they're trusted staff, and aggregation guards against casual exposure, not a determined insider. The server never serves weekly or monthly roll-ups. A week graph is the client plotting seven daily values.
- Why: simple; with FlowPay's little demo data, any real *k* would hide almost every day.
- Rejected: small-cell suppression under *k* (hiding sum and count together). It only works alongside "no roll-ups", because a weekly total minus the visible days recovers a hidden day (differencing).
- Revisit if: admins stop being hand-provisioned staff, or roll-ups are added.
- Who: you.

**S-29.11 Serve closed days plus today, with today marked `partial: true`. Late events may still move past days.** `partial` is computed when queried (the row's day equals today in IST) and isn't stored. Because buckets use event time, an event that arrives late (consumer lag, Debezium down over midnight) updates its own day's row, and nothing special handles it.
- Why: today is useful but would look like a drop on a graph unless flagged; "closed" only ever means "probably complete" under event time.
- Rejected: closed days only; freezing past days.
- Who: you.

**S-29.12 One endpoint: `GET /v1/admin/summary?days=N` (default 7, max 31).** It returns `days: [{day, payIns:{sum,count}, transfers:{sum,count}, partial}]` plus `now: {wallets, disputes:{open, won, lost}}`. Stocks (wallets, disputes) are current values only, with no history. There's no customer count.
- Why: one request draws the dashboard. The `days` cap bounds the scan. Current-only stocks keep one forward-only row per entity enough; history would need opened/resolved days per row.
- Shape: the controller is the endpoint only, with one small query per metric behind it; they meet only in the response DTO (modular-code rule).
- Rejected: one endpoint per metric or per area; stock history; customer count from `KycVerified`.
- Who: you (one endpoint, current stocks, no customers), Claude (the `days` cap, the DTO shape).
- **Amended (#68 design, 2026-11-26): each of `open`, `won` and `lost` also gives its disputed amount, summed per currency (S-29.21).**

**S-29.13 The service is `reporting-service`.** Its schema:
- `funding_fact` and `transfer_fact`: `event_id` PK (also the dedup), `day` (IST, from `ce_time`), `amount`, `currency`.
- `wallet`: one row per wallet keyed by wallet id, `ON CONFLICT DO NOTHING`. A redelivery is harmless, so it needs no `event_id`. **Amended (#68 design, 2026-11-26): keyed by the event id instead (S-29.19).**
- `dispute`: one row per `dp_…`, with its status upserted forward-only on the rank OPEN < LOST < WON (a late win moves LOST to WON). Reapplying a status changes nothing, so redelivery is harmless.
- Disputes are current counts only (open, won, lost), with no "opened per day" flow.
- Who: you (name, dispute counts, layout), Claude (the idempotency per table, the status rank).

**S-29.14 `admin` is guarded twice, like `ops`: the platform's filter chain refuses `/v1/admin/**` without the role in every service, and each admin use case's policy checks the role again.** reporting-service answers a non-admin `REPORTING_ADMIN_ONLY` (403); a role gate reveals nothing, so never 404.
- Why: the same defence in depth as ADR-0010's ops gate. The edge rule catches a use case that forgot its policy; the policy catches an endpoint mounted outside the prefix. In the shared chain, so no service can mount an admin path unguarded.
- Rejected: the path rule alone; a rule only in reporting-service.
- Who: you ("double layer protection, just like other places"); Claude (the code, the gate in every service).

**S-29.15 One consumer group per projection: `reporting-service.funding-facts` on `flowpay.wallet.wallet`, `reporting-service.transfer-facts` on `flowpay.wallet.transfer`, each its own listener and dispatcher.** (#67 design, 2026-11-26)
- Why: Kafka commits offsets per group, so one projection is rebuilt by resetting its group alone and the others keep theirs. The inbox is keyed by `(consumer_group, event_id)`, so the groups never collide in it.
- Rejected: one group for all of reporting, as notification-service does (a rebuild replays every projection at once).
- Cost: one more consumer and listener per projection.
- Who: you ("we can independently reset them in case we need to rebuild").

**S-29.16 A flow event without `ce_time` goes to the DLT at once (`NonRetryableEventException`).**
- Why: a fact's day is the event's own. Falling back to the consume time puts money on a wrong day silently; skipping drops it from the totals silently; only the DLT shows someone.
- Rejected: fall back to the consume time; skip.
- Who: you.

**S-29.17 A fact is keyed by the event id (`ce_id`), not by the Funding's or Transfer's own id.**
- Why: your proposal was the business id, stored but not returned, since it also catches a buggy re-publication under a new event id. Two things decided against it. Wallet writes one outbox row per Transfer in the Transfer's transaction, and a redelivery re-sends that row with the same `ce_id`; a second event id needs a wallet bug that would also double-notify, so it is fixed in wallet. And "store it but don't return it" is what ADR-0014 rejects: the store's shape is the access control. A `transferId` points at wallet's Transfer row (and both Customer IDs) for as long as it exists, so it is pseudonymous personal data for good; an event id points at nothing once wallet's outbox (7 days) and the topic (7 days) drop it.
- Rejected: the business id as key (stored, not returned).
- Cost: a duplicate re-published under a new event id would be counted twice.
- Not for stocks (#68): a Wallet's or a dispute's row must be found again to move its status forward, so stocks are keyed by the entity's id. **Amended (#68 design): true of disputes only; a Wallet row never moves, so it takes the event id too (S-29.19).**
- Who: you chose option (b) after Claude's pushback (event id with a 15-minute slot, S-29.18).

**S-29.18 A fact keeps a `slot`: the event's `ce_time` cut down to its 15-minute bucket in UTC. The IST day is derived when queried (`(slot AT TIME ZONE 'Asia/Kolkata')::date`), never stored. Supersedes S-29.6's stored `day`.**
- Why: your point: a projection storing only the day can never be re-bucketed for older history if the zone rule changes, since replay reaches back only 7 days and the fact table is the durable copy. Every zone's offset is a whole number of 15 minutes (India +5:30, Nepal +5:45), so a slot lies within one calendar day in any zone and any zone's day can be derived. The exact time was not kept: with the amount it matches one row in wallet's tables (its `created_at` and amount), a side door back to the Customer, and "return only the day through the DTO" relies on the response's shape, which ADR-0014 rejects.
- Rejected: (a) day only, as the issue had (no re-bucketing ever); (c) the exact `ce_time` (your first proposal: re-identifies a transaction).
- Cost: at FlowPay's volume a slot and an amount can still be unique; accepted like small buckets in S-29.10, since admins are trusted staff and no rows are served.
- Who: you chose (b); Claude found the 15-minute option.

**S-29.19 A `wallet` row is keyed by the `WalletProvisioned` event id and holds nothing else. Amends S-29.13 (wallet id) and S-29.17's note on stocks.** (#68 design, 2026-11-26)
- Why: Claude pointed out that ADR-0014's reason for keying stocks by the entity's id ("a row must be found again to move it") doesn't hold for Wallets: a Wallet row is written once and never moves. So the #67 trade comes back: the wallet id would make a re-publish under a new event id harmless, but leaves a roster of every Wallet id, joinable to wallet's rows for good; the event id points at nothing once wallet's outbox and the topic drop it.
- Rejected: the wallet id (as S-29.13 and the issue had).
- Cost: a wallet bug re-publishing one Wallet under a new event id counts it twice. Plain redelivery keeps the `ce_id`, so the inbox and the PK catch it.
- Who: you, after Claude laid out both keys (you first said you'd forgotten what stocks were for; Claude re-explained flows vs stocks).

**S-29.20 No Wallet status column. The row is only its key.**
- Why: your second idea was a status for open, closed and frozen counts. wallet-service has no such states and publishes no events for them, so the column would have no writer and always read "open". Added when those events exist.
- Who: you proposed, Claude pushed back, you agreed.

**S-29.21 A `dispute` row keeps the disputed amount and currency; the summary gives count and amount, summed per currency, for each of open, won and lost.**
- Why: your proposal: admins want the money at risk, not only how many. Every dispute event carries the amount, so a `DisputeWon` seen first still writes a whole row. Only the status ever updates; payment-service never changes a disputed amount.
- Weighed: ADR-0014's "a live counter leaks each event as its delta". A sum moves by one dispute's exact amount, which with the time matches one Top-up; you accepted it like S-29.10's quiet days, since admins are trusted staff and no rows are served. Per currency, since summing currencies is meaningless.
- Who: you (amount, all three statuses, per currency); Claude raised the live-counter rule.

**S-29.22 The dispute status is stored as an explicit rank, OPEN 1 < LOST 2 < WON 3, held by `DisputeStatus` by hand (never `ordinal()`), with `ck_dispute_status IN (1,2,3)`. It moves in one upsert, `ON CONFLICT ON CONSTRAINT pk_dispute DO UPDATE SET status = excluded.status WHERE dispute.status < excluded.status`.**
- Why: your proposal was the enum's number, compared on arrival, so nothing but the status needs storing. Claude's two fixes, which you accepted: an ordinal changes meaning when a variant is added or reordered (an INQUIRY before OPEN would turn every stored OPEN into something else), so the rank is written out; and "read, compare in Java, write" races (two events for one dispute both read OPEN, WON writes, then LOST overwrites it; a rebalance can briefly give one partition to two consumers), so the comparison sits in the statement, under the row lock.
- Rejected: `ordinal()`; comparing in Java; a Postgres enum type (ordered too, but adding a value mid-order is migration friction, and the rank lives in Java already).
- Who: you (store the number), Claude (explicit rank, compare in SQL).

**S-29.23 Rebuilding a projection: never truncate its table; delete its consumer group's `inbox` rows, then reset the group's offsets. Documented in reporting's `docs/schema.md`.**
- Why: you saw that replaying onto existing rows is safe (every write is idempotent) but not what to avoid. Claude: truncating first keeps only the topic's 7 days, losing every older row for good; and since the inbox keeps 14 days, longer than the topics, a reset alone replays events whose inbox rows still exist, so the dispatcher skips them all and nothing is rebuilt.
- Limit: forward-only replay can't undo a row a bug moved too far (a lost dispute marked WON); that takes a repair migration.
- Who: Claude (both traps), you (the idempotency).

**S-29.24 Wallet and dispute listeners get their own consumer groups, `reporting-service.wallets` on `flowpay.wallet.wallet` and `reporting-service.disputes` on `flowpay.payment.dispute`, following S-29.15. A dispute event with a blank id or a non-positive amount is a poison event, sent to the DLT; `flowpay.payment.dispute.DLT` is added to `topics.txt`.**
- Who: Claude, following S-29.15 and S-29.16.

**S-29.25 Every sum in the summary is a list with one `{currency, sum, count}` per currency, `sum` as ADR-0004's string. A day, or a dispute status, with nothing in it has an empty list. Used for `payIns`, `transfers` and each of `disputes.open`, `won` and `lost`.**
- Why: you: FlowPay isn't building multi-currency, but if it did, the dashboard would have a currency dropdown and one graph per currency, so the API gives one entry per currency; a quiet day has "just nothing". Claude: each graph needs its own count, so the count is per currency too (accepted); and an empty list is the honest zero, since a `0.00` would need a currency nothing reported.
- Rejected: one `{amount, currency}` per metric assuming INR (wrong the day a second currency arrives, and every row stores one); a zero in INR on a quiet day (a made-up currency); one count across currencies.
- Amends #69: "zero sums and counts when nothing happened" became "empty lists"; the issue was updated.
- Who: you (per currency, nothing on a quiet day, the dropdown), Claude (count per currency).

**S-29.26 `days=N` is today and the N − 1 days before it, 1 to 31, default 7; outside that a 422 validation problem, not a number a 400. An empty `days=` is the default (Spring reads it as missing).**
- Who: you (the meaning of N); Claude (the codes, following the platform's handler, and the empty case, found by a test).

**S-29.27 Today comes from the service's `Clock`, not the database's `now()`. Java works out the range's days, the query sums the facts from the first day's start up to tomorrow's start grouped by India day, and Java fills in a day the query returned nothing for. `partial` is `day == today`, worked out in Java.**
- Why: you: the service's clock. Claude's reason: a test can stop it (at 23:55 IST, say) to prove `partial` and the day edge; a database clock can't be pinned. Claude also untangled a mix-up: you asked whether missing days go to the DLT, but the DLT holds poison events (received, unreadable); a missing day is one with no events, so no rows, and `GROUP BY` returns nothing for it. The upper bound at tomorrow's start leaves out an event dated in the future by a clock ahead of ours.
- Rejected: `generate_series` in SQL to fill the days (needs the range from the same clock anyway; Java already has it); the database's clock.
- Amends #69: "`partial` … computed in the query" became "computed in Java"; the issue was updated.
- Who: you (service clock), Claude (fill in Java, the bound).

**S-29.28 The summary's reads run in one read-only `REPEATABLE READ` transaction, so Postgres gives them one snapshot.**
- Why: without it, a dispute moving OPEN → WON between the open and won reads could be counted twice or not at all. You judged that not critical; Claude pointed out the fix is one annotation and costs nothing (Postgres reads lock no rows, so no writer waits), and you took it.
- Rejected: separate autocommit reads (the inconsistency, for no saving); a single SQL statement for everything (against #69's one small query per metric).
- Who: you (accepted), Claude (proposed).

**S-29.29 Each fact table gets an index on `slot` (`V4__fact_slot_index.sql`).**
- Why: facts are kept for good and the summary reads at most 31 days, so without it every read scans every fact ever recorded. Cost: one more index write per fact. The stocks get none: the summary counts and sums all their rows.
- Who: Claude (I-33.1 left it to #69).

**S-29.30 An end-to-end check never compares a total. It reads the summary before acting and checks how much each total grew. It waits for a quiet "before" read, meaning two reads 3 s apart agree. It counts growth across the later read's days, each against the same day in the earlier read, with `days=2`.**
- Why:
  - The summary covers everything the stack ever did. Bruno reruns and the other e2e tests keep adding to it, so a fixed total can't pass twice.
  - The quiet read stops a late event from an earlier test from counting as this test's.
  - Counting over the later read's days handles a read just before IST midnight paired with one just after. A fact lands on today or tomorrow, both in the later read, and the day that dropped off the front had nothing new.
  - Each check runs twice: once as soon as the growth shows, then again on a quiet read. So something counted late, such as a resent paid webhook or a Declined Transfer, still fails the test.
- Rejected:
  - A currency per test, as `SummaryApiTest` does with its rows: top-ups and Transfers only take INR.
  - A fresh stack per test: minutes each.
  - "At least" checks: they would miss double counting, the one thing a projection must not do.
- Cost:
  - A few seconds of waiting per read.
  - Nothing else may move money while a test runs, so e2e test classes run one at a time.
- Who: Claude (the user: "do end to end thorough testing, and bruno coverage").

**S-29.31 CI checks every dispute outcome: OPEN then WON (the win resent once), OPEN then LOST, and a late win (LOST then WON, which must end WON and be counted once). Bruno covers a dispute too, beyond the issue's scope, using Stripe test mode.**
- How Bruno does it: `pm_card_createDispute` opens a dispute; updating it with evidence `winning_evidence` wins it.
- Why: the stock's ranked upsert (S-29.21) is only proven when real events arrive in real order. In Bruno, the dispute's real path (Stripe → `stripe listen` → payment-service's workflow → outbox → reporting) is something CI's signed fake webhooks never exercise.
- Rejected: a lost dispute in Bruno. It forfeits A's money on every run.
- Cost: Bruno needs `sk_test_…` as the secret variable `stripeSecretKey` and the dispute endpoint's `stripe listen`.
- Who: Claude.

**S-29.32 Refusals are checked with real Keycloak tokens: a Customer and `ops` each get 403 `REPORTING_ADMIN_ONLY`, and no token gets 401.**
- Why: S-29 makes `admin` a role beside `ops`, not above it, so ops being refused is the case most likely to go wrong if someone ever adds a hierarchy. Real tokens prove the realm's own role mapping, which the service tests only simulate.
- Who: Claude.

**S-29.33 The rebuild criterion is proven by two replays, each followed by the same summary over 31 days.**
- **Replay onto the rows:** schema.md's documented rebuild (delete the inbox and the consumer groups, keep the rows). It proves nothing double counts.
- **Replay into an empty database:** every table truncated. It proves the rows all come back.
- A replay is complete when the inbox is back to its row count from before; only then is the summary compared.
- Truncating is allowed only on the e2e stack, where every event is minutes old and within retention. schema.md still forbids it in production.
- Rejected: comparing only the summary. In the first replay it matches before the replay has even started.
- Cost: the test runs last (`ClassOrderer.OrderAnnotation`, `@Order(Integer.MAX_VALUE)`) and alone. It needs Postgres's superuser (`docker compose exec psql`) and a Kafka admin client in the e2e module.
- Who: Claude.

**Open after this session:** ~~the pay-out metric (waits for pay-outs)~~ (dropped with pay-outs, S-28.2). Quiet days, closed days, endpoints, and the name and schema were settled in S-29.10 to S-29.13.

## S-30. A Top-up step that breaks (whole-project review R1–R3, 2026-11-27)

The review (`review/2026-11-27-whole-project-review.md`) found that the Top-up workflow's forward path has no failure handler. S-21.13 registers a compensation at every step, but `compensate()` runs only on named business outcomes. A step failing non-retryably (a bug or a broken invariant) skips the compensations and fails the workflow. S-21.13's "FundWallet is the pivot: nothing after it can fail" was wrong (Claude's). S-21.14 handled a *compensation* that breaks; nobody asked the same question for a *step*. **Decided, not built yet: build first in the next session.**

**S-30.1 R1: FundWallet breaks after the charge → refund straight away and alert.** Applies to any non-retryable failure out of FundWallet (e.g. Funding not found / not pending). The workflow calls `saga.compensate()`: refund, then release.
- Why (you): "holding money for internal reasons, that's not exactly a proper way to handle money." The Customer gets their money back without waiting for staff.
- Safety nets already built: a refund that breaks holds in REFUND_NEEDS_ATTENTION (S-21.14); the release alerts if the Funding is COMPLETED (row 0.32), so a refund on top of a credited Wallet can't pass quietly.
- Rejected: hold for an operator (like REFUND_NEEDS_ATTENTION) to choose refund or fund.
- Why catching here doesn't break S-16.8: activity retries are unlimited, so an outage never reaches the workflow as an `ActivityFailure`; only a non-retryable failure does. S-21.13's "never from a catch-all" is amended to: catch `ActivityFailure` from a step, never a plain exception (that fails the task, and a deploy resumes it, S-21.14).
- Who: you (refund); Claude (the S-16.8 argument).

**S-30.2 R2: the cancel or status call breaks while the Customer may still pay → wait, never close.** A broken `cancelPaymentIntent` / `paymentStatus` in `PaymentSettlement` (incl. the "UnexpectedPaymentStatus" throw) doesn't fail the workflow. It alerts and calls again on `StatusPolling`'s schedule (1 min doubling to 1 h, then hourly), alerting again every 24 h, like the release (S-21.14). A `paymentSucceeded` / `paymentCanceled` signal still ends the wait at any time and the normal path follows (fund, or release).
- Why: only a live workflow can fix this by itself: the late "succeeded" webhook reaches it and the Wallet is funded. A dead workflow drops that webhook.
- Rejected: ignore it and leave it to the reconciliation (you, first idea). The reconciliation treats AWAITING_PAYMENT as "a charge may arrive" and wouldn't flag it; it only reports anyway, so the Customer waits a day for a human.
- Cost: about 11 history events per call while it keeps failing; continue-as-new not handled (same as S-21.14).
- Who: you (wait); Claude (why not ignore).

**S-30.3 R3: a step whose retries never pass alerts after 15 minutes, then every 24 h.** Unlimited retries stay (ADR-0013). A blip that passes stays silent; only the same call failing for 15 minutes alerts (ALERT marker), then once per 24 h while it persists — not once per retry. Mechanism (attempt count / first-attempt time in the activity, or a metric) is Claude's call at build time.
- Why: retries were silent, so a poison failure could keep a charged Top-up stuck forever unseen.
- Rejected: 24 h for the first alert (you, first answer), too late with a Customer's money involved; an alert per retry (you asked; it floods).
- Who: you (24 h reminders, 15 min first); Claude (only persistent failures alert).

**S-30.4 Every step gets a "this step breaks" test.** Each activity call in the Top-up workflow is tested failing non-retryably, besides its designed outcomes, and the outcome asserted (refund, wait, alert). Also: the reconciliation flags a Top-up stuck at PAID (charged, not funded); today `Expected` treats PAID as normal.
- Why (you: "I told you to build rigorous tests"): the tests covered only the designed outcomes; nothing asked "what if this step blows up".
- Scope extension (Claude): the same sweep over every Temporal workflow (disputes incl. R4 REFUND_FAILED, reconciliation) as part of this fix.
- Who: you.

**Open:** R4–R23 and the other review decisions (R8 client_secret, R11 admin lock 2, R12 note PII, #71 as a taught session); the alerting baseline and the ledger reconciliation "eventually".

## S-31. Walkthrough: reporting-service, top-level package (2026-11-27)

The first manual walkthrough segment after the review: reporting-service's top-level package. **Decided, not built yet.**

**S-31.1 `CurrencyTotal` enforces `sum > 0`.** Its Javadoc promised a positive sum, but the constructor checked only nulls and `count >= 1`.
- Why: a promise in a comment that the code doesn't check is a lie waiting to happen; every summed amount is positive (ADR-0004 checks, payload regex), so a zero or negative sum is a bug.
- Rejected: soften the Javadoc.
- Who: you.

**S-31.2 The shared types move to `reporting.shared`.** `CurrencyTotal` and `ConsumedFormats` sat at the service root beside the boot class and the configurations, used by all three modules.
- Why: the root mixed wiring with a shared kernel; a named package says what it is and keeps the root to the application and its configuration.
- Rejected: `common`, `kernel`, a name per content (`money`, `payload`).
- Cost: none; plain Java, so ArchUnit's domain rule allows `summary.domain` to depend on it.
- Who: you (subpackage, name).

**S-31.3 Each consumed payload carries its own version.** `ConsumedFormats.V1` goes; each payload record declares `VERSION = 1`, and `ConsumedFormats` keeps only formats.
- Why: a version is not a format; each payload states what it reads, and a v2 of one event changes one record.
- Rejected: a separate `ConsumedVersions` constant.
- Who: you.

**S-31.4 The `ConsumedPayloads` holders are flattened, and the records renamed.** Both `flow.api` and `stock.api` had a `final class ConsumedPayloads` holding nested records used only from other classes in the same package. The records become top-level package-private types suffixed `Payload` (`FundingCompletedPayload`, `TransferCompletedPayload`, `WalletProvisionedPayload`, `DisputeChangedPayload`), which sets them apart from the producers' records in `libs/contracts`; the type constants come straight from the contract records in each listener.
- Why (you): a nested type that's only used outside its holder gains nothing from nesting; two classes with one simple name confuse stack traces and search. The suffix ends the name clash that forced the fully qualified contract names.
- Rejected: keep the producers' names and use the contracts' fully qualified names in the listeners.
- Who: you.

**S-31.5 Reporting's amounts match wallet's checks (ADR-0004), for now.** Facts and disputes get `CHECK (currency IN ('INR'))` and a per-currency scale check (`scale(amount) <= 2` for INR), in a new migration and as `INVARIANT_BREACH` registry entries; the payload regexes narrow to match (INR, at most 2 decimals). Claude's first framing (match a `NUMERIC(p,s)`) was wrong: ADR-0004 forbids declared precision because Postgres rounds before the CHECK runs.
- Why: the code deviated from ADR-0004 (free-text currency, up to 4 decimals).
- Rejected: a loose projection recorded as a deviation.
- Cost: a new currency at a producer dead-letters its events in reporting until reporting adds it too ("for now": revisit with multi-currency).
- **Amended (S-32.8 impact analysis, 2026-11-29): no new migration.** The whole batch rewrites reporting's migrations in place, so the fact checks go into V2 (on `flow_fact` alone) and the dispute checks into V3.
- Who: you.

**S-31.6 One constraint registry per service, in a service-level `persistence` package holding only it (option A).** E.g. `wallet.persistence.WalletConstraints`, `reporting.persistence.ReportingConstraints`; all four services move. History, not a rule, put them apart: wallet's sits in `wallet/wallet/persistence` though it lists every wallet module's constraints (it dates from M1, when that module was alone); kyc's in its only module's `persistence`; payment's and reporting's at the root. The platform takes exactly one `ConstraintRegistry` bean (`getIfAvailable`), so per-module registries can't exist today.
- Why (you): clean and consistent, with no platform change.
- Rejected: B, the platform merging every registry bean so each module declares its own and the platform registers its own tables (`pk_inbox`, `pk_outbox`, idempotency); it touches `libs/platform` and all four services.
- Cost: each service still re-lists the platform tables' constraints.
- Rejected (place): the service root beside the boot class.
- Who: you.

**S-31.7 Walkthrough fixes are batched.** S-31's changes are built together when the reporting walkthrough ends, not one by one while reading.
- Why (you): read while the usage budget lasts.
- Who: you.

## S-32. Walkthrough: reporting-service `flow` module (2026-11-27)

**Decided, not built yet** (batched, S-31.7).

**S-32.1 `Slot.day()` goes; the real day rule is tested.** The day is derived only in SQL (`(slot AT TIME ZONE 'Asia/Kolkata')::date`, S-29.18) inside `FlowFactRepository.totalsPerDay`; `Slot.day()` was used only by `SlotTest`. `SlotTest` keeps the bucketing tests and the "a slot lies within one day in any zone" property; the day's boundaries (a minute before India's midnight on that day, midnight on the next) are tested through the production read.
- Why it happened (Claude, #67): the fact module was built before its read path (#69). With no query to call, Claude stated the rule in Java and unit-tested it, and the listener test retyped the SQL. #69 added the real query and neither was revisited.
- Why (you): "why are we not testing what we have? and why are we testing what we aren't using?"
- Who: you; Claude (how the test reaches the read).

**S-32.2 The midnight test calls the real query.** `FlowFactListenerTest.anEventAMinuteBeforeMidnightInIndiaLandsOnThatDay` retyped the `AT TIME ZONE` expression, so a broken repository expression left it green. It goes through the production read instead (S-32.1).
- Who: you.

**S-32.3 `DAY_ZONE` moves to `reporting.shared`.** India days are a service-wide rule (ADR-0014); on `flow.domain.Slot` it made `summary.domain.SummaryRange` depend on flow's domain for a constant.
- Who: you.

**S-32.4 `FlowFact`'s currency Javadoc follows S-31.5.** It promised that a currency wallet-service adds later is still recorded; with the INR check, it is dead-lettered until reporting adds it.
- Who: you.

**S-32.5 Topic names become constants in `libs/contracts`, beside `TYPE`.** Every consumer's `@KafkaListener(topics = ...)` used a typed string; a typo there fails silently (the listener just never receives anything). Scope: every service's listeners, not just reporting. Producers' topics come from the outbox routing; whether that config can use the constant is checked at build time.
- Why (you): "bad practice. TYPE is good."
- Who: you.

**S-32.6 The fact count is a `long` end to end.** `DSL.count()` is a `Field<Integer>` widened into `CurrencyTotal`'s `long`; the query reads it as a `long` instead.
- Who: you ("ok").

**S-32.7 A module reaches another's data through that module's use case, never its repository (option a).** `summary.usecase.ReadSummary` imports `flow.persistence.FlowFactRepository` and `stock.persistence.{Wallet,Dispute}Repository`; instead flow and stock each expose a read use case (e.g. `flow.usecase.ReadFlowTotals`) that summary calls. Precedent: `ledger.usecase.Ledger`, `limit.usecase.ReadWalletLimits`.
- Why (you): "this is a problem. it shouldn't call the persistence directly." ADR-0005 says a feature "never reads another feature's tables"; the code had read "through a method" loosely, as any method on the owner's repository.
- Rejected: (b) a consumer-owned port interface, as ADR-0005 words it (an interface with one implementation, which the same ADR advises against); (c) summary querying the fact tables itself.
- Scope: **reporting now, in the batch.** The same pattern is in wallet and payment, about 20 imports (funding → `wallet.persistence.WalletRepository`, dispute → `funding.persistence.FundingRepository` and `topup.persistence.TopUpRepository`, transfer → `limit.persistence.LimitTierRepository` and `activity.persistence.ActivityPaging`, wallet → `ledger.persistence.LedgerAccountRepository`, …). **Still to solve:** fix it in each service when its walkthrough reaches it, and clarify ADR-0005's wording then.
- Who: you.

**S-32.8 The two fact tables collapse into one `flow_fact` table with a `flow` column.** `funding_fact` and `transfer_fact` have identical columns. They become `flow_fact(event_id, flow, slot, amount, currency)`, with `flow` checked to the `Flow` values and an index on `(flow, slot)`.
- Why (you): FlowPay won't grow far enough for flows to need columns of their own. One table means one insert and one query, and a new flow (pay-outs) is an enum value, not a new table, migration, grants, registry entries and jOOQ class.
- Rejected: keep two tables and only remove the duplicate code in `FlowFactRepository`.
- Cost: ~~rebuilding one projection (S-29.15) becomes `DELETE … WHERE flow = ?` instead of `TRUNCATE`~~ **corrected (impact analysis, 2026-11-29):** the documented rebuild (S-29.23) never empties a table; it deletes the projection's inbox rows and resets its group's offsets, and the groups stay one per flow (S-29.15). So one flow is still rebuilt alone, and the procedure doesn't change. A `DELETE … WHERE flow = ?` is only for a repair migration, cheap at this size. The real costs are the edited migrations below and a wiped local database.
- **Impact analysis (2026-11-29):**
  - **Migration: V2 and V4 are rewritten in place, not followed by a forward migration (you: "its dev anyway").** V2 creates `flow_fact` with `pk_flow_fact`, `ck_flow_fact_flow`, `ck_flow_fact_slot`, `ck_flow_fact_amount` and the grants; the `(flow, slot)` index replaces V4's two slot indexes. Flyway rejects any database migrated from the old files (checksum mismatch), so the local compose volume is wiped; e2e starts empty anyway. Rejected: a forward migration copying the rows (they convert cleanly, the flow being their table), which a deployed database would need. **This stops being an option at the first real deployment:** from then on only forward migrations.
  - **`flow` is a `smallint` code written by hand, never `ordinal()` (you).** Why: a stored name breaks when a Java constant is renamed; a hand-written number doesn't. Cost: psql shows 1 and 2, not names. Rejected: `text` checked to the names; a Postgres enum type (already rejected for the dispute status, S-29.22).
  - **The key stays `event_id` alone (you).** Why: event ids are random UUIDs made fresh per event (`Outbox`'s `UUID.randomUUID()`), never derived from a Funding or Transfer id, so a FundingCompleted and a TransferCompleted can't share one in practice. Rejected: `(flow, event_id)`, guarding a collision that won't happen.
  - **Code:** `FlowFactRepository.insert` loses its switch; `totalsPerDay` becomes one query filtering on `flow`, and the private helper taking a `Table<?>` and three fields goes. jOOQ has no converter configured, so the repository maps the code by hand. `Flow`'s Javadoc ("each has its own fact table") changes.
  - **The code lives in persistence (you).** `FlowFactRepository` holds ~~both directions of~~ the `Flow` ↔ code mapping, and `Flow` stays a plain enum. **Built with the encoding only (I-37.2):** nothing reads a flow back from a row. Why: S-33.3's rule. The dispute's `rank` stays in the domain because its order means something there (a win outranks a loss); a flow's code means nothing outside storage. Rejected: a `code` field on `Flow`, like `DisputeStatus.rank`.
  - **The whole batch rewrites in place (you).** S-31.5's dispute checks and S-33.2's `wallet(wallet_id)` go into V3 too, and V4 is folded into V2. No new migration in reporting; one wipe covers it all.
  - **Registry:** the 7 fact entries become 4 (`pk_flow_fact` Expected; the three checks Invariant breach). S-31.5's INR and scale checks then go on one table: 2 entries, not 4.
  - **Tests and e2e:** `FlowFactListenerTest`'s lookups and `SummaryApiTest`'s `funding()`/`transfer()` helpers move to `FLOW_FACT`; `ReportingProjections.wipe()`'s `TRUNCATE` list changes. `ReportingRebuildTest` names no table and is unchanged.
  - **Docs:** `docs/schema.md` (tables, the index paragraph, the constraint table, the grants).
  - **Unaffected:** the consumer groups, listeners, inbox, `ReadSummary`, the API, Debezium (no reporting table is captured), Bruno.
  - **One migration or two with S-31.5 (you: Claude's call):** neither; with V2 rewritten in place, S-31.5's checks go straight into it.
- Who: you (the merge, in place, the code, the key); Claude (the cost correction, the impact map).

**Next (you):** a manual read of `flow` later; this segment was Claude's overall analysis.

## S-33. Walkthrough: reporting-service `stock` module (2026-11-29)

Status: **Decided, not built** (batched, S-31.7). Before this, `flow`'s jOOQ was explained in the session: the named-conflict insert, the inlined zone (bound parameters would make the SELECT's and GROUP BY's day expressions differ), the WHERE on raw `slot` for the index, and `fetchGroups`. No decision came from that.

**S-33.1 Stock maps payload to domain the way flow does: a helper class in `api`.** Today flow uses `Facts.of(flow, event)`, while stock puts the mapping on the payload record (`DisputeChanged.at(status)`). Stock gets a helper like `Facts` (e.g. `Disputes.of(status, event)`), and the payload records are left as pure data.
- Why (you): "we need to keep it similar… i would rather keep the Fact type of structure." One shape across modules. The payload stays a tolerant reader and nothing else.
- Rejected: a mapping method on each payload record (stock's style) for both modules.
- Goes with S-31.4 (the flattened `…Payload` records).
- Who: you.

**S-33.2 The wallet table is keyed by Wallet id, not event id.** Today `wallet(event_id)` counts `WalletProvisioned` events, and V3 admits the cost: a double count if one Wallet were ever published under two event ids. `WalletProvisionedPayload` reads `walletId` (`@NotNull`, a UUID), and the table becomes `wallet(wallet_id)` with `pk_wallet` on it. So the count is of Wallets, not events.
- Why (you): a Wallet id is not personal data under ADR-0014: "its just an id, and its an uuid, so its more or less randomized." The Customer ID and Handle are still ignored.
- Rejected: keep the event id (the V3 reading, which treated the Wallet id as pointing at a Customer).
- Cost: the existing rows have no Wallet id to convert, so ~~the migration drops and recreates the table, and the wallet projection is rebuilt by replay (S-29.23)~~ **amended (S-32.8 impact analysis, 2026-11-29): V3 is rewritten in place with `wallet(wallet_id)`, and the local database is wiped with the rest of the batch.** The V3 comment, the `RecordWallet` and `WalletRepository` Javadoc and `docs/schema.md` change with it, and a test covers "one Wallet under two event ids counts once".
- Who: you.

**S-33.3 `rank` stays in the domain as the one source of the order; decoding moves to persistence.** `DisputeStatus.rank` was both the domain rule (a status only moves up: OPEN < LOST < WON) and the `smallint` stored in `dispute.status`, with `ofRank()` decoding rows in the domain and the Javadoc naming the table. After the fix:
- The domain keeps `rank`, documented as "stable, never derived from declaration order" with no mention of the table.
- `ofRank()` moves to `DisputeRepository` (or a small persistence mapper), looking the status up by `getRank()`, so the order still exists in one place.
- `DisputeStatusTest`'s stored-ranks test moves with it.
- Why: the order and the stored numbers are one piece of knowledge, not two. The upsert compares the stored numbers in SQL, so they can never change apart, and splitting them would only duplicate that knowledge, with a test to catch drift (information leakage, per Ousterhout). Decoding a row is persistence's mechanics, though, and moving it costs no duplication. The rule taken from this: duplicated knowledge is worse than a little impurity, but trim a layer's leaked mechanics when it's free.
- Rejected: a full split (the domain declares the order, persistence keeps its own number ↔ status table, a test keeps them in step). Also rejected: leaving it as is.
- Who: you, on Claude's recommendation (you asked for it: "do you think a single impure source of truth is generally better…?").

**S-33.4 `DisputeStock` is renamed `Dispute`.** One dispute's current state isn't a "stock" (the stock is the counts). In `reporting.stock.domain` it is the dispute as reporting sees it, matching the `dispute` table. `DisputeState` was rejected because it would carry a field called `status` (state vs status).
- Why (you): "feel free to give it the proper name." Claude chose.
- Who: Claude, at your request.

**S-33.5 The earlier decisions extend to stock.**
- S-32.6: `DisputeRepository.totalsPerStatus` reads its count as a `long`.
- S-32.7: summary stops calling `WalletRepository.count()` and `DisputeRepository.totalsPerStatus()`. Stock gets a read use case (e.g. `stock.usecase.ReadStockTotals`).
- S-31.5: `dispute` gets the INR currency and scale ≤ 2 checks.
- Who: you (no objection).

**Noted, no change:** the "under the row's lock" race in `moveForward` is not tested. Each dispute's events share a partition (keyed by Top-up), so one consumer handles them in order; every sequential ordering is tested. The upsert itself, the `UPDATE (status)`-only grant and the ranking (which matches payment's OPEN → WON|LOST, LOST → WON) were found sound.

**Next (you):** your own read of `stock`, then `summary`.

## S-34. Walkthrough: reporting-service `summary` module (2026-11-29)

Status: **Decided, not built** (batched, S-31.7). Found sound: the `REPEATABLE READ` read-only transaction (one snapshot for the four reads, blocking no writer), `days` checked at the edge and again in `SummaryRange`, and every day in the range listed, quiet ones included. Already covered: S-32.7/S-33.5 (the three foreign repositories become flow's and stock's read use cases) and S-32.3 (`DAY_ZONE`).

Also found: `SummaryApiTest` already tests IST midnight through the real query (`factsAreSummedPerIndiaDayAndCurrency` at 23:45/00:00 IST, `factsOutsideTheRangeAreLeftOut`). So for S-32.1/S-32.2, the production day rule is tested, just not beside `Slot`. S-32.2's fix can be removing `FlowFactListenerTest`'s copy of the SQL and leaning on these.

**S-34.1 The `Clock` bean moves to `reporting.shared`.** Today it is in `summary.usecase.SummaryUseCaseConfiguration`, yet it is one bean for the whole app. Any other module injecting a `Clock` would silently depend on summary's configuration.
- Why (you): "move it to shared". The service-wide beans sit beside the service-wide types (S-31.2).
- Who: you.

**S-34.2 A test fixes "today" at the IST/UTC date split.** Every summary test stops the clock at noon IST, where the IST and UTC dates are the same, so `SummaryRange.endingAt` using a UTC date would pass them all. A new test stops the clock at 00:05 IST (18:35Z the day before) and expects today to be the IST date, partial, with the range ending there.
- Why (you): "add the test". The risky window is 00:00–05:30 IST.
- Who: you.

**S-34.3 The summary tests drop USD.** `factsAreSummedPerIndiaDayAndCurrency` inserts a USD funding fact, which S-31.5's INR-only CHECK will reject (the only USD in the tests). It becomes INR only.
- Why (you): "drop usd". It follows from S-31.5, which this cost was missed in.
- Cost: grouping by currency is no longer proven against the database, since only one currency can exist. The per-currency shape (lists of `CurrencyTotal`, `GROUP BY currency`) stays for a future currency, and its test comes back with that currency's CHECK.
- Who: you.

**S-34.4 `SummaryRange` owns the "today is partial" rule.** `ReadSummary` computes it today as `day.equals(range.today())`, while `SummaryRange`'s Javadoc states the rule. The range answers it instead (e.g. `range.isPartial(day)`).
- Why (you): "sounds good". The rule lives where it is described.
- Who: you.

**S-34.5 The dispute totals are an `EnumMap` throughout.** Today `DisputeRepository` sorts by status and promises rank order, and `Summary` then does `Map.copyOf`, which keeps no order. It becomes an `EnumMap<DisputeStatus, …>` from the read to `Summary`, kept unmodifiable.
- Why (you): "EnumMap is good, its faster too." It is an array indexed by ordinal, so it is faster and smaller. The bigger point is that it says the keys are statuses and gives a fixed iteration order.
- Note for the build: `new EnumMap<>(map)` throws on an empty non-`EnumMap` map, so build it with `new EnumMap<>(DisputeStatus.class)` and then `putAll`. Iteration follows declaration order (OPEN, LOST, WON), which is display only. The stored meaning stays `rank` (S-33.3).
- Rejected: drop the order promise and the `ORDER BY` on status.
- Who: you.

**Next:** reporting's walkthrough is done (top level, flow, stock, summary). Then build the S-31 to S-34 batch, with the S-32.8 impact analysis (you) first.

## S-35. Walkthrough: notification-service (2026-11-30)

The next walkthrough segment: simplest services first (you), so notification, then kyc, then wallet and payment; S-30 waits with payment. **Built** (I-39).

**S-35.1 notification-service keeps its own `Amount`; it doesn't move to `Money`.** I-13.13 stands: `Amount` only displays, takes any ISO currency (tolerant reader) and refuses negatives.
- Rejected: `libs/money`'s `Money`, whose `Currency` enum is INR only, so a new currency would dead-letter its events.
- Against S-31.5 (reporting: INR only): reporting stores and sums amounts, notification only prints them (Claude's reading).
- Cost: `Amount` keeps the scale that arrives, and the payload regex allows 0 to 4 decimals, so `500.5` would show as ₹500.5. Wallet's amounts have two decimals, so it shouldn't show up today.
- Who: you.

**S-35.2 `NewNotification`'s factories move to their own class.** The record keeps its name and only its data and checks. Its factories were about 170 of 211 lines.
- Rejected: keep them as static factory methods on the record (the usual Java convention).
- **It lives in `api` as `Notifications`, mapping consumed events like reporting's `Facts` and `Disputes` (S-33.1).** The listener's handlers stop unpacking payloads; `TransferCompleted` gets two methods, sent and received. The message wording stays in `domain`.
- Rejected (place): `domain`, taking loose values; the listener would still unpack every payload.
- Cost: `NotificationTemplates` becomes public, and `api` decides which event produces which message.
- Who: you (own class, `api`); Claude (the name).

**S-35.3 Small domain fixes.** `Amount`'s Javadoc gives the tolerant reader as its reason, not "contexts share no Money type" (stale since I-13.13). `note` and `reason` become `@Nullable`, payload records included. The `disputeHold` helper goes. The record and its factories take the two UUIDs in one order.
- Who: Claude (you: no objection).

**Consuming segment (2026-11-30):**

**S-35.4 One listener per topic, not one for all three.** `KycListener` (2 event types), `WalletListener` (6) and `TransferListener` (2), each with its own dispatcher and consumer group: `notification-service.notify-kyc`, `.notify-wallet`, `.notify-transfer`.
- Why: segmented code, one job per class (you). Also, with no `concurrency` set, the one listener has one thread, so a failing Transfer event's backoff (1+2+4+8 s) holds up KYC and Wallet notifications too (from Spring Kafka's defaults; not run).
- Rejected: keep one listener (Claude's pick): one purpose, fewer parts, nothing to rebuild per topic (reporting's reason, S-29.15), a late notification harms nobody, and the likeliest cause of retries, the database, stops all three threads anyway.
- Rejected: a listener per event type: it would read whole topics to skip most of them, and lose the order between types on a topic.
- Cost: three dispatchers and three groups to watch; a failing event still delays the rest of its own topic. New groups start at the oldest event (up to 7 days): the unique key on event and recipient stops repeats, but the inbox doesn't (its key includes the group), and an event skipped the first time could notify late. Nothing is deployed, so only the local stack sees it.
- With it: `docs/schema.md`'s "One listener, consumer group …" changes, and the platform Javadoc that says a retry blocks only "its partition" is corrected.
- Who: you (split); Claude (class and group names).

**S-35.5 A Handle is only checked for being there: `@NotBlank` and at most 255 characters.** The copy of wallet-service's format (`^[a-z0-9.]{3,32}@flowpay$`) goes.
- Why: notification only prints the Handle, and wallet-service already enforces its format. With the copy, a looser format at wallet-service would dead-letter every event carrying a new Handle here. `reason`, `note` and the currency are read tolerantly already.
- Rejected: keep the strict check (a malformed Handle is caught before a customer sees it).
- Cost: a malformed Handle from wallet-service would be printed as it came.
- With it: the malformed-Handle DLT test uses a blank one, a test shows that a Handle in an unfamiliar format still notifies, and the `ConsumedPayloads` Javadoc's "a Handle that is not one is a poison event" goes.
- Who: you (loosen); Claude (255, the tests).

**S-35.6 An INR amount must have exactly two decimals, checked in the payload records.** Anything else goes to the DLT. Other currencies keep 0 to 4 decimals (S-35.1), since some have none or three.
- Why: `₹500.1234` would mean money had gone wrong upstream, and the customer would be shown it; a Handle in a new format is a reasonable change (S-35.5), this is not. wallet-service's `Money` always writes two, so it can't happen today.
- Rejected: keep 0 to 4 for INR (every event notifies, an odd amount reaches the customer and nobody is alerted).
- Cost: a producer's wrong scale means no notification until it's fixed and replayed. Stricter than reporting's "at most 2" (S-31.5), which only sums.
- Unchanged: zero is still accepted, unlike in reporting.
- With it: S-35.1's cost (₹500.5) is closed for events; `Amount` itself still keeps the scale it is given. A test: an INR amount with another scale goes to the DLT.
- Who: you.

**S-35.7 The redelivery test proves the inbox alone.** It sends one event id twice, the second time with a different customer: the unique key (event + recipient) lets that through, the inbox (event id) doesn't. The unique key already has its own test (`NotificationRepositoryTest`).
- Why: with the same customer twice, either guard alone kept it green.
- Rejected: leave it; check for the inbox row (Claude's first idea: a row proves a write, not that the second delivery was skipped).
- The inbox mechanism itself is tested in kyc-service's `EventConsumerTest` (`anEventDeliveredTwiceHasItsSideEffectOnce`), so this proves notification's listeners go through it.
- Who: you (change it); Claude (how).

**S-35.8 The missing-`ce_time` check moves to the platform, as a method on `ConsumedEvent` (`requiredTime()`).** (Built with S-36, I-38; notification's `occurredAt` still to go.) It returns the time or throws `NonRetryableEventException`, so the event goes to the DLT. `time()` stays nullable for handlers that don't need it.
- Why: notification's `occurredAt` and reporting's `Facts` hold the same rule with the same message.
- Rejected: a copy per service (no edit outside notification, but every later service that needs the time copies it again).
- Cost: `libs/platform` and reporting's `Facts` change in notification's batch.
- Who: you (platform); Claude (the name).

**Storage and endpoints segment (2026-11-30):**

**S-35.9 The Inbox stays in arrival order (the Notification's id), not event time.** The Javadoc and `docs/schema.md` say so.
- Why: an inbox shows new messages first, and `occurredAt` is there to see. A replayed event then appears at the top, unread, with its old time.
- Rejected: sort by `occurred_at`: a late one lands deep in the list and may never be seen, and it needs a new index and a cursor of time and id.
- Cost: messages can show out of event order. S-35.4's split makes that a little likelier ("Wallet ready" before "identity verified" while the KYC listener retries).
- Who: you.

**S-35.10 Small storage and endpoint fixes.** `MarkNotificationReadController`'s `@ExceptionHandler` (the only one in a controller) moves to an exception handler (named and scoped in S-35.13). `NotificationConstraints` is added in a service-level `persistence` package (S-31.6; it was missing, an ADR-0007 gap). `NotificationResponse.Page` gets an `of(...)`. `docs/schema.md` loses "M1" from its title, and its "never holds PII" admits the Transfer note. Whether the note should be stored at all (R12) waits for wallet, where it starts.
- Who: Claude (you: no objection).

**Tests, docs and e2e segment (2026-11-30):**

**S-35.11 The e2e suite checks Notifications.** After a successful top-up, the Customer's Inbox has the "Wallet is ready" and the "was added to your Wallet" Notifications. notification-service also waits for `migrate-notification` (R19's e2e half).
- Why: no e2e test looked at anything notification does, so it could stop notifying and e2e would stay green. It's the only automated place with the real producers, Debezium and notification together; the service's own tests publish their own events.
- Rejected: only fix the wiring (e2e stays about money, Bruno covers Notifications by hand).
- Cost: a few seconds, and e2e now fails when notification does.
- Who: you.

**S-35.12 Small test and docs fixes.** All ten event builders in the tests use the producers' contract records (the KYC, Wallet and Funding ones were hand-written JSON, so a renamed field went unnoticed). `Events` splits into building and talking to Kafka, and the listener test into three. `NotificationConstraintsTest` is added. `ServiceTest`'s "share one application context" is corrected (`TransferTraceTest` gets its own). The unused `notification_debezium` role leaves the local setup; existing databases keep it, and V1's comment stays (Flyway checksum). `schema.md` gets the three listeners; `CONTEXT.md` says the Inbox isn't the platform's `inbox` table.
- The review's "`CONTEXT.md` uses Inbox for two things" was wrong: only the code does (package and table).
- Who: Claude (you: no objection).

**While reading the code (2026-11-30):**

**S-35.13 One controller per resource; use cases stay split.** `ListNotificationsController` and `MarkNotificationReadController` become one `NotificationController` (`@RequestMapping("/v1/notifications")`, two endpoints, two use cases injected). Its errors go to `NotificationExceptionHandler`, a `@RestControllerAdvice(assignableTypes = NotificationController.class)` at `HIGHEST_PRECEDENCE` (I-14.8). Paths and answers don't change.
- Why (the user): "I have seen split use cases, that's our thing, but split controller? for one endpoint each?" And exception handling never sits in a controller.
- The two controllers followed no decision; every other service groups a resource's endpoints (`TransferController`, `TopUpController`, `KycApplicationController`). A controller split stays right where the caller or the error answers differ (ops, webhooks).
- Also found: payment's `ManualSettlementController` and `RefundRetryController` (one endpoint each, same ops path prefix, one shared handler) have the same shape, while `DisputeOpsController` holds both of its endpoints. Left for the payment walkthrough.
- Who: you (the split and the in-controller handler); Claude (names).

**S-35.14 An insert that skips or updates on a duplicate always names the key that may collide: by constraint (`onConflictOnConstraint(Keys.…)`) where a generated one exists, otherwise by columns (`onConflict(…)`). No bare `onConflictDoNothing()`. Every insert is jOOQ's `insertInto`: `.set(COLUMN, value)`, or columns and `.values(...)` for several rows in one statement (the Postings).** (2026-12-01)
- How it came up: the user felt the inserts differed between repositories. All 24 production inserts already use `insertInto` (23 with `.set`); the conflict clause is what differs: 8 have none, 5 name the constraint, 5 name columns, 6 name nothing.
- Why: the bare form ignores a clash on any unique key. All six bare tables have only their primary key, so it's no bug today, but a unique key added later would have its violations silently taken as "already there".
- Columns where there's no constraint to name: kyc's one-open-application rule is a partial unique index, and the platform library has no generated table classes.
- Build: `IdempotencyStore.claim` with the notification batch (`onConflict(CUSTOMER_ID, KEY)`); payment's five (`ReconciliationRepository` run and fee, `TopUpTraceRepository`, `PaymentEventLog`, payment's `DisputeRepository`) with payment's walkthrough, which also adds an ArchUnit rule against `onConflictDoNothing()` (it can't pass before they're fixed). Existing inserts that name columns where a constraint exists switch in their service's walkthrough.
- Rejected: leaving it (safe until the next unique key). Raw SQL strings (no compile-time check of columns and types).
- Cost: one line per insert; with a new unique key, a clash fails loudly.
- Who: you (the rule, proposed by Claude); Claude (the build order and the ArchUnit check).

**Walkthrough complete; built 2026-12-01 (I-39), committed as 040e628 and pushed 2026-12-04.** Then kyc, wallet, and payment with S-30. Reporting's leftovers went first (S-36).

## S-36. Reporting follow-up, before notification is changed (2026-12-01)

The user wanted reporting cleared first ("i would like to clear up the reporting service before modifying the notification service"), so it was rechecked against the whole-project review and S-35.

**S-36.1 (R11) The admin summary gets its second guard: `Action.VIEW_SUMMARY`, an `admin`-only policy, enforced by `ReadSummary`.** Policy `SummaryPolicies.view` answers `REPORTING_ADMIN_ONLY`, as the path check does.
- Why: ADR-0010 says admin endpoints are guarded twice exactly as `ops`'s, and every allowed staff request is logged. Reporting had only the path check, and the allowed-request record is written by the `Authorizer`, so an admin reading the summary left no authorization record.
- **Corrects I-35.2** ("No use-case policy … as for `ops`"): the `ops` use cases do call `authorizer.enforce`.
- Rejected: amending ADR-0010 to one check and no access record for admin.
- Cost: `SummaryResource` carries nothing, because the policy reads only the role; one audit line per read.
- Who: you (add it, proposed by Claude); Claude (names).

**S-36.2 Small fixes with it.**
- S-35.8's `ConsumedEvent.requiredTime()` is built here instead of with notification, since `Facts` needs it too.
- The Wallet redelivery test sends the same event id with a different Wallet, so only the inbox can stop it (S-35.7's idea). Facts keep their test: their key is the event id, so the trick can't tell the guards apart.
- Two claims get tests: the summary's one snapshot, and two updates of one dispute at once (review, Tier 8).
- A dispute id of spaces is refused by the payload. It passed `@Size(min = 1)` and was then thrown out by `Dispute` as a retryable error, so it was retried before the DLT; `schema.md` already said "at once".
- Docs: ADR-0014 and `CONTEXT.md` say how a rebuild works (the group's inbox rows go too), ADR-0009 lists `admin`, `ServiceTest`'s Javadoc.
- `Events` splits into building and talking to Kafka, and the two listener tests into one per listener (as S-35.12).
- Who: Claude (you: no objection).

## S-37. Walkthrough: kyc-service (2026-12-05)

Package by package: `api`, `crypto`, `domain`, `persistence`, `usecase`, `registry`; tests and docs skipped (you). S-37.n is the walkthrough's K-n. Items 1 to 15 were listed first (earlier decisions that apply to kyc, and the review's kyc findings); 16 on came up while reading. Checked and not applying to kyc: S-32.7 (one module), S-35.8 (kyc never reads `ce_time`), S-35.12 (the JSON in `EventConsumerTest` is the platform's own test events), S-35.14 (`insertIfNoneOpen` already names its columns and the partial index's `WHERE`).

**Earlier decisions, applied to kyc:**

**S-37.1 (S-31.6) `KycConstraints` moves to a service-level `kyc.persistence`,** as notification's and reporting's.

**S-37.2 (S-32.5) The listener takes its topic from a constant.** `KycApplicationSubmitted` is internal (ADR-0011), so it stays in kyc and gets `TOPIC = KycVerified.TOPIC`: one string in `libs/contracts` for the topic all three event types share. `OutboxRelayTest` uses it too.
- Who: rule, you (S-32.5); the constant's place, Claude.

**S-37.3 (S-34.1) The `Clock` bean leaves `KycUseCaseConfiguration` for `kyc.shared.ClockConfiguration`,** as reporting's.

**S-37.4 Controllers are endpoints only: `DateOfBirth.parse(String raw, LocalDate today)` in the domain,** like `Pan.parse` and `LegalName.parse`. It throws `InvalidIdentityDetailException` (never echoing the value), so the controller's `try` and inline 422 go and the advice is the one 422 path. `Command.dateOfBirth` becomes a `String`.
- Asked (you): why not a `LocalDate` in the DTO? A bad date would be Jackson's generic 400 ("Failed to read request"), not a 422 on the field, and Jackson's message would quote the PII. Why a narrow `try`? So a `DateTimeParseException` from deeper code isn't reported as the client's 422.
- With it: evidence decryption needs the date without the age rules (old evidence stays valid), so it keeps going through the constructor.
- Who: you.

**S-37.5 (Lombok) `KycApplicationEventListener` keeps its hand-written constructor, with a comment saying why,** as notification's listeners (I-39): the dispatcher is built there from the routes, not injected, so Lombok has nothing to generate. Listed as a Lombok gap at first; corrected when building (Claude). Confirmed (you): "its not just assignment and bean injection, rather separate logic inside constructor". The Lombok rule covers constructors that only assign.

**S-37.6 Unused catch variables become `_`** (controller, `KycCryptoProperties`, `EvidenceCipher` ×2; the crypto ones go with S-37.17).

**S-37.7 `docs/schema.md` loses "M1" from its title** (as S-35.10).

**From the whole-project review, not decided (open):**
- **S-37.8 (R16)** A dead-lettered verification leaves the application SUBMITTED, so every resubmit answers 409. With #71. **Decided and built 2026-12-28** (branch `m5/open-questions`; ADR-0002 amended):
  - **An application the Identity Registry can't answer for steps aside.** After the quick retries it stays SUBMITTED and the consumer moves on: no dead letter. A scheduled job asks again, every few minutes, about applications SUBMITTED for too long. One still undecided after about 24 h alerts a human.
  - Why: nothing has to tell "the registry is down" from "it fails for this one person". In an outage everyone steps aside and is picked up when it is back; if one person fails, only they wait. Applications don't depend on each other, so their order doesn't matter.
  - Why not as the database (S-2.7, wait in the queue): the registry has no `SELECT 1`. kyc handles one event at a time, so waiting on one bad case would block everyone.
  - Rejected: a circuit breaker plus waiting (you, at first). While one bad case blocks the queue, the breaker sees only its failures, which look like an outage. Without the blocking a breaker is optional: skipped at our size.
  - Rejected: trusting a provider's `/health`. It can say "ok" while the real check fails.
  - Rejected: the simulator as a separate service. The timeout and retry wrapper already exists; it would add only a network hop.
  - Cost: a scheduled job, a query and an alert to look after; after an outage a decision comes up to one job interval late.
  - In code (Claude): `VerifyKycApplication.prepare` returns `Unanswered` instead of throwing, so the event is done. `VerifyWaitingKycApplications` runs every 5 minutes over applications SUBMITTED for 5 minutes or more, through the same two steps, so the `WHERE status = 'SUBMITTED'` guard keeps job, event and replicas from deciding twice. All of them each run, no batch limit: with one, a few that always fail could take every place.
  - In code (Claude): one alert a day with the count and the oldest, not one per application, which an outage would turn into a flood. Cost: someone who becomes overdue just after an alert is counted only in the next day's. When it last alerted is in memory: a restart may repeat it, and each replica sends its own.
  - Side benefit: an application whose event was dead-lettered (evidence that can't be opened) is also SUBMITTED, so the job decides it once the cause is fixed, without a re-drive.
  - Who: agreed. You: keep trying until it succeeds, one bad case can't be predicted. Claude: wait in the database, not in the queue. You then likened it to a frequent reconciliation job.
- **S-37.9 (R14)** The dev crypto keys ship in the jar (`local` profile in `application.yml`).
- **S-37.10 (R14)** The registry simulator is wired in every profile.
- **S-37.11 (R14)** Nothing notices an HMAC key change. Partly answered by S-37.17 and S-37.23 (Tink's key-id prefix is part of the digest).
- **S-37.12 (R14)** Evidence PII is kept forever; no purge.
- **S-37.13 (R15)** `Pan.toString` shows 5 of 10 characters.
- **S-37.14** Contract records have no validation (`KycVerified{}`: NPE, retries, DLT).
- **S-37.15** The duplicate-PAN race has no end-to-end test.

**Where they go (2026-12-05, you, on Claude's suggestion):** S-37.8 with #71's design. S-37.9 to .12 to the deploy-readiness review before the gateway (production config, secrets, retention; moved after the gateway, S-40). S-37.14 is decided once for every service, in the wallet walkthrough (wallet and payment have the same contract records). S-37.13 and .15 are decided now, before the wallet walkthrough.

**S-37.13 decided (you): `Pan.toString` shows nothing: `Pan[***]`.** A PAN is mostly predictable (the fourth letter is the holder type), and no use needs a partial value: kyc never logs one, and support has no screen. Rejected: keeping the last 5 (half the value), the last 4 (still a partial identifier, with no reader).

**S-37.15 decided (you): a service test forces the duplicate-PAN race with a barrier.** Two applications with the same PAN, both Confirmed: each `handle` runs in its own transaction, and a spy on `panAlreadyVerified` holds both at a barrier after the check, so both pass it. One commits VERIFIED; the other's `decide` hits `uq_kyc_application_verified_pan` and rolls back with nothing announced; its retry is REJECTED `DUPLICATE_PAN`. Fast, runs on every build. Rejected: e2e (slow, and it can't force the timing); leaving it to the two halves already tested (the joining step is what would break silently). The retry is called directly, as the dispatcher would: Kafka's retry itself is `EventConsumerTest`'s.

**S-37.14 decided (you, 2026-12-07, in the wallet walkthrough): every contract record checks its required fields in a compact constructor,** `Objects.requireNonNull` per component that isn't `@Nullable`, events and Temporal activity requests/results alike, for every service. A producer fails before it writes a bad one. A consumer's dispatcher can't build one: Jackson wraps the NPE as a `JacksonException`, which `EventDispatcher` already turns into `NonRetryableEventException`, so the event goes to the DLT at once instead of failing deep in a handler (or, for `KycVerified` without `verifiedAt`, provisioning from half an event). An activity request with a null now fails in the payment workflow that builds it; one arriving anyway (contract skew between deployments) fails at Temporal decode and is retried, showing up as a stuck activity.
- Rejected: Bean Validation `@NotNull` on the components (the dispatcher would name the field, but `libs/contracts` needs `jakarta.validation-api` and producers aren't checked unless they validate too); leaving it as is and documenting it (a malformed record costs a few retries before the DLT).
- Cost: notification-service reads its own tolerant payload records, so the check doesn't reach it (by design: it reads only what it shows).
- Who: you (compact constructors); Claude (offered the options).

**While reading the code:**

**S-37.16 `KycProblems.invalidField` returns `ResponseEntity<ProblemDetail>`, like `refused`.** The status is set in one place and callers stop wrapping it.
- Who: you.

**S-37.17 Google Tink replaces the hand-built crypto: `Aead` for the evidence, `Mac` for the PAN fingerprint.** `EvidenceCipher` and `PanHmac` become thin adapters; the nonce, byte layout, key-id map, `decodeKey` (with its int flag) and the byte-array records' layout code go. Keys become Tink keysets; the dev keys are regenerated; nothing to migrate (no deployed data).
- Why (you): "aren't there much much better security libraries for java? … why roll our own security code". Only AES-GCM and HMAC came from the JDK; the envelope around them was ours, and that is what Tink is built for: misuse-resistant (no nonce or layout to choose), tested against Project Wycheproof, keysets with rotation.
- Rejected: Guava `Hashing.hmacSha256` / Commons Codec `HmacUtils` (HMAC only; the key handling stays ours), Commons Crypto (low level, no rotation), keeping the hand-built code (correct and tested by 27 tests, but against itself: no known-answer vectors).
- HMAC too, for consistency (you): the JDK HMAC was fine, but two ways to load keys side by side would be odd. Tink's 5-byte key-id prefix makes a digest from another key not match.
- Cost: a dependency; digests grow from 32 to 37 bytes; the crypto tests are rewritten. Tink protects the algorithm, not the keys: S-37.9, .11 and .12 stay open.
- Who: you (Tink, for both); Claude (how).

**S-37.18 Domain null checks: `Objects.requireNonNull` in constructors; `parse` takes a non-null `String`; "required" belongs to `@NotBlank`.**
- Why (you): IntelliJ flags `value == null` as always false. kyc's packages are all `@NullMarked` and NullAway fails `compileJava`, so our code can't pass null. Nulls arrive only through reflection (Jackson, jOOQ, config binding), and the API's `@Valid @NotBlank` already refuses a missing field before `parse`.
- Cost: a null that does get through is a 500 (NPE), not a 422: right, as it can only be a bug.
- Kept: the empty-after-trimming checks (a domain rule; the domain doesn't rely on the API having run).
- Who: you (the question); Claude (where it ends).

**S-37.19 `KycApplication`'s "if and only if" checks become two plain checks each,** with their own messages, instead of `(status == REJECTED) != (rejectionReason != null)`.
- Who: you.

**S-37.20 `KycHistory` filters the rejected applications once,** in a private `rejected()`.
- Who: you.

**S-37.21 jOOQ `forcedType` converters for kyc's two enum columns.** And one rule in the shared codegen convention mapping `timestamptz` to `Instant` for every service, which changes every repository: a common item, built in each service's walkthrough batch.
- Why: every service maps enums and times by hand (`name()`/`valueOf`, null ternaries, `OffsetDateTime`).
- Who: you (converters); Claude (the timestamp rule's scope).

**S-37.22 Persistence returns facts: `history()` returns `List<KycApplication>`, the use case builds `KycHistory`; the `isOpen()` guards leave `insertIfNoneOpen` and `decide`.**
- Why (you, layer seams): domain rules don't belong in a repository. The guards were also redundant: a decided application inserted breaks `ck_kyc_application_decided_at` (an invariant breach), and `decide` on an open one fails at `decidedAt().orElseThrow()`.
- Who: you.

**S-37.23 `panAlreadyVerified(Digest)`: `WHERE pan_hmac = ? AND status = 'VERIFIED'`, no self-join.** The join only existed to look up the application's own digest. `prepare` already opens the evidence, so it computes the digest and passes it to `handle` in `Answered`. `id <> ?` goes too: the application being checked is SUBMITTED and can't match.
- Who: you (no join); Claude (no id exclusion, where the digest comes from).

**S-37.24 `GetCurrentKycApplication` reads `history()` once and takes the newest in Java;** REPEATABLE READ goes, since one read can't disagree with itself.
- Who: Claude (found); you (yes).

**S-37.25 The Resilience4j Spring Boot starter replaces the hand-wired `Retry` and `TimeLimiter`.** Settings move to `resilience4j.retry.instances.identity-registry` and `resilience4j.timelimiter.instances.identity-registry`; `RegistryResilienceProperties` goes; `check()` stays synchronous (the starter's instances are injected, not `@TimeLimiter`, which needs a `CompletableFuture`).
- Rejected: Spring Framework 7's `@Retryable` (no timeout); keeping the core modules by hand.
- Cost: the project is on Boot 4.1, so the starter must support it; if it doesn't, back to you.
- Who: you (starter); Claude (injected instances).

Also looked at and left as is (you: "the rest is okay"): three ways of building outbox events; time cut to microseconds in two use cases; "missing application" handled two ways in the verifier; the registry is a stand-in, so it wasn't read in depth (its tests pass).

**Walkthrough complete (2026-12-05).** The suite was green before the batch: kyc 245 tests. Open: S-37.8 to S-37.15. **Built** the same day (I-40), uncommitted.

## S-38. Walkthrough: wallet-service (2026-12-06)

wallet-service package by package, smallest first (you): `activity` → `limit` → `ledger` → `wallet` → `funding` → `dispute` → `transfer`. Tests and docs skipped (you). Before it, Temporal's deprecated `workers-auto-discovery.packages` was replaced in wallet and payment (`register-activity-beans`, plus `workflow-packages` in payment; main 9e77ef2).

### `activity`

Earlier decisions, applied:
- **W-1 (S-37.21)** `ActivityPaging` takes `Field<Instant>`; `Timestamps.toColumn` goes. Built with wallet's codegen change.
- **W-2 (S-37.19)** `ActivityItem`'s two "if and only if" checks become two plain checks each, with their own messages. You noticed them first as IntelliJ's "double negation".
- **W-3 (S-37.6)** The unused catch variable in `ActivityCursor.decode` becomes `_`.
- **W-4 (S-37.18, the other side)** `ValidCursor.Validator.isValid` takes `@Nullable String`: Bean Validation passes null for a missing parameter, so the check is right and the type was wrong.
- **W-5 (review, doc drift)** `ActivityPosition`'s javadoc stops claiming every id is wallet's own UUIDv7 (Funding ids come from payment's `StartTopUp`). The order is total because the ids are unique, not because they are v7.

Settled earlier and not reopened: the third not-provisioned advice (I-16.2), REPEATABLE READ (the review: "held up"), a late-committed earlier-dated movement skipped while scrolling (0.24).

Asked (you): what `ActivityPosition` is for. Claude explained that it is where a page stopped. An offset would repeat items when new ones arrive. The id breaks ties on equal timestamps. The unsigned UUID order makes the merge in Java match Postgres's `ORDER BY id`. You also learned that Spring injects every bean of a type into a `List<T>` constructor parameter, which is how `ReadActivity` gets the four sources.

**S-38.1 `ActivityPage.fetchSize` goes; `limit + 1` is inlined** in `ReadActivity` and `merge`.
- Why (you): a method for `+ 1` hides nothing. Its positivity check repeated the controller's `@Min(1)`.
- Cost: two places must agree on the `+ 1`; `merge`'s javadoc says so.
- Who: you.

**S-38.2 `ActivityFilter` becomes an enum: `DEFAULT`, `WITH_CANCELLED`.**
- Why (you): it is one boolean. Only `FundingActivity` reads it; the transfer and dispute sources take it and ignore it. Claude's view: this isn't a Liskov break, since those movements can never be Cancelled and so they keep the port's contract, but the parameter means something to only one source. Kept centralised, so the API's one spelling doesn't drift.
- Gain: `FundingActivity.statusesFor` becomes an exhaustive `switch`, so a new value breaks the build there instead of being silently ignored.
- Rejected: the record, whose case was combining future flags freely; none are planned.
- Who: you (enum, names).

**S-38.3 `ActivityItem.Status` splits: `sealed interface Status permits MovementStatus, HoldStatus`.**
- `MovementStatus` is PENDING, COMPLETED, DECLINED, CANCELLED. `HoldStatus` is HELD, RELEASED, LOST.
- `sent` and `funding` take `MovementStatus` and `disputeHold` takes `HoldStatus`, so passing the wrong family is a compile error. `disputeHold`'s own check and `isHoldOutcome()` go.
- The constructor keeps one rule: a `HoldStatus` only on a DISPUTE_HOLD OUT item. It depends on kind and direction, since a release is DISPUTE_HOLD IN with COMPLETED, so the type alone can't carry it.
- Asked (you): "how can you even model Status differently?" Your proposal was a base type with two implementing enums, as with sealed interfaces and records. Claude confirmed that Java enums can implement a sealed interface.
- Rejected: one flat enum with a runtime rule (the factories accept the wrong family); splitting `ActivityItem` itself into sealed variants (too much change for one rule).
- Who: you (split, names).

**S-38.4 `ActivityPaging` stays in `activity.persistence`, and its javadoc says why:** it isn't a repository but the SQL form of `ActivityPosition`'s order, which every source query must use.
- Asked (you): a persistence class of static methods returning jOOQ pieces is "so strange". Claude's answer: persistence means the code that speaks SQL, not only repositories.
- Rejected: moving it into `ActivityPosition` (the domain would import jOOQ); inlining it in the four queries (four copies of the paging rule, which drift into skipped or repeated items); a generic `KeysetPaging` in `libs/platform` (only one user).
- Who: Claude (recommended), you ("a naming feeling weird doesn't exactly mean its wrong").

**S-38.5 The API's enum strings are spelled out:** `ActivityResponse` maps `kind`, `direction` and `status` through exhaustive `switch`es that return literals, not `.name()`.
- Why: renaming a Java constant no longer changes the API (as the review's `HttpStatus.name()` finding), and a new constant breaks the build until it is given a string. `Status` needs no `name()`.
- Cost: none on the wire; the strings are today's.
- Who: you.

**S-38.6 `ActivityCursor` moves from `api.dto` to `activity.api`,** next to `ValidCursor`.
- Why: it is a codec between the cursor string and `ActivityPosition`, not a payload shape.
- Cost: `dto.ActivityResponse.Page` imports `api.ActivityCursor`, a subpackage depending on its parent. That's harmless within one feature. Rejected: having the controller encode `next` (mapping in the controller, against S-37.4).
- Who: you (move); Claude (where); you (confirmed `activity.api`).

**S-38.7 `filterOf(include)` stays in the controller:** turning a request parameter into the filter is endpoint work.
- Who: you.

**Flow:** `GET /v1/wallets/me/activity` → `ActivityController` (`@ValidCursor` decodes the cursor; `filterOf`; `limit` 1–50) → `ReadActivity.page`, one REPEATABLE READ read-only transaction. The wallet is found by the token's `sub`, or the request is answered 404 not-provisioned. Each of the four `ActivitySource`s (sent and received Transfers, Fundings, dispute holds) is asked for `limit + 1` items older than the cursor. Each source's query uses `ActivityPaging` on its own table, and Transfers pass through the policy (`ShownTransfers`). → `ActivityPage.merge` sorts newest first and keeps `limit`. If anything is left, the last item shown becomes `next`. → `ActivityResponse.Page`, with `next` encoded by `ActivityCursor`.

### `limit`

**Earlier rules applied:**
- W-6: a codegen forcedType maps the `currency` column to the `Currency` enum, wallet-wide, so `Currency.valueOf(row.getCurrency())` goes from every repository (the same move S-37.21 made for `timestamptz`).

**Review findings, routed elsewhere:** nothing in `limit` is a money-path finding; the review found the limit races sound.
- The `LocalLimitsGuard` profile check (Tier 4, "profile guards check only the profile name") goes to the deploy-readiness pass with the other profile guards.
- M1, the `pendingTotal` scan, is funding's. L2, `GetMyWallet` not being one snapshot, is wallet's.

**S-38.8 `LimitTier.wouldExceed` moves to `Money` as `exceeds(Money limit)`:** `compareTo(limit) > 0`, so reaching a limit exactly is allowed and scale is ignored; a currency mismatch throws, as `compareTo` does.
- Callers: `soFar.plus(amount).exceeds(limit)` for windowed limits; `amount.exceeds(maximum)` for single-movement maximums, which drops the `Money.zero` padding in `TransferChecks` and `OpenFunding`.
- Why: comparing two amounts is `Money`'s job; a static three-argument helper on a tier record hid that.
- Rejected: keeping the static on `LimitTier` (callers pad with zero to reuse it).
- Who: you (move to `Money`); Claude (instance-method shape).

**S-38.9 a jOOQ converter maps `interval` to `Duration`:** a forcedType in the shared `JooqCodegen.kt`, its converter with the platform jOOQ helpers. It refuses an interval with years or months, since a month has no fixed length.
- `LimitTierRepository.window()` goes; `LimitTier` takes the `Duration` straight from the record.
- Why: type mapping is codegen's job, and one converter serves any later `interval` column.
- Who: you (converter); Claude (shared, months refused there).

**Flow:** `GET /v1/wallets/me` → `GetMyWallet` → `ReadWalletLimits.of(walletId, tierName)`, read-only. `LimitTierRepository.get` loads the tier; `windowStart(now)` from the `Clock`. Transfer persistence answers `WindowTotals` (outflow, inflow since the window start); funding persistence answers `FundingWindowTotals` and `BalanceCapReservations`; `Ledger.held` adds held money. → `LimitUse`s and a `BalanceCapUse`, remaining clamped at zero, bundled as `WalletLimits`. These sums take no locks, so they are display-only. The deciding reads happen in `TransferChecks` and `OpenFunding`, through the same ports, after the wallet's ledger accounts are locked.

### `ledger`

**Earlier rules applied:**
- W-2 (S-37.19): `LedgerAccount`'s `kind.isCustomer() != (walletId != null)` becomes two plain checks with their own messages.
- W-6 and S-37.21: converters for `currency` and `kind` (`LedgerAccountKind`), and `timestamptz` → `Instant`; `valueOf`, `Timestamps.toColumn` and `.toInstant()` leave both repositories.

**Review findings:** the review found no way to corrupt balances (double entry, lock order and `Money` held). R17's ledger half is S-38.15; the `CONTEXT.md` Ledger Account definition missing the Disputed account goes to the doc sweep; R7's "any IllegalArgumentException is non-retryable" (the ledger throws it for caller bugs) is decided with `funding`.

**Model, as taught (for the interview):** Postings are the money moving (signed, per Ledger Account); a Journal Entry is the ledger's own key grouping postings that sum to zero, knowing nothing of the business; `transfer`, `funding` and `dispute_hold` point to it (`journal_entry_id`), so the business → ledger reference gives each feature one real foreign key, the ledger never migrates for a new feature, a Declined outcome is a business row with no entry, and a dispute hold can own two entries. "The ledger records what happened to the money; the business tables record why."

**S-38.10 `Ledger` splits in three, all in `ledger/protocol`; `ledger/usecase` goes.** `ReadLedger` (`mainBalance`, `disputedBalance`, `held`: unlocked, display only), `PostToLedger` (`mainBalanceId`, `systemAccountId`, `lock`, `lockWithWholeWallet`, `post`), `OpenLedgerAccounts` (S-38.12).
- Why: `Ledger` was a noun in a `usecase` package and mixed "never decide on this" balances with the locked protocol; one class offered both, so a caller could take the wrong one. Nothing in the ledger is an entry point; every class is an operation other features call, which is what `protocol` names.
- Rule set here, for every package from now on: `usecase` holds only verb-named use cases; anything else gets a name for its job (preferably a verb) and a package for its role. Open in wallet: the four `*Activity` sources, the three `*Events` mappers, `ShownTransfers`, `LimitTierPolicy`, `WalletUseCaseConfiguration`, each raised with its package.
- `PostToLedger` over `UpdateLedger`: a ledger is posted to, append-only; "update" reads as CRUD.
- Cost: ArchUnit's `onlyTheLedgerBuildsLockedAccounts` names `PostToLedger`.
- Who: you (split, verb names, `protocol`, all three there); Claude (`PostToLedger`, the lookups go with the protocol, `ReadLedger` not a use case either).

**S-38.11 The lock takes the currency.** `lock(ids, currency)`, `lockWithWholeWallet(walletId, others, currency)`; `LockedLedgerAccounts` gets one constructor `(accounts, wholeWallets, currency)` that refuses an account in another currency. `requireCurrency` and its four call sites go; `heldBy(walletId)` loses its currency parameter.
- Why: a check four callers had to remember becomes part of the step they can't skip; the duplicated constructor existed only to dodge the ArchUnit rule's count of `this(…)`.
- Who: you (one constructor, fold into lock); Claude (the currency on the snapshot, `heldBy`).

**S-38.12 `OpenLedgerAccounts.forWallet(walletId, currency, now)`** opens the Main Balance and the Disputed account, `MANDATORY`, in `ProvisionWallet`'s transaction. A new ArchUnit rule: only `ledger..` uses `ledger.persistence`.
- Why: `ProvisionWallet` was the one feature reaching into the ledger's repository.
- Who: you (a ledger operation); Claude (name, rule).

**S-38.13 Small:** `JournalEntry.currency()` goes (unused); `PostToLedger.post` returns `void` (no caller used the list); `@Transactional` at class level: `PostToLedger` and `OpenLedgerAccounts` `MANDATORY` (the id lookups are step 1 of the protocol), `ReadLedger` `readOnly`.
- Who: Claude; you (agreed).

**S-38.14 Persistence:** `sumCustomerBalances` filters `currency = ?` (it labelled a sum of every account with the asked currency); `findSystemAccountId`'s Customer-kind guard moves to `PostToLedger.systemAccountId` (S-37.22, persistence returns facts).
- Who: Claude; you (agreed).

**S-38.15 The ledger reconciliation (R17, S-11.1, S-11.11) is built in wallet's batch:** a scheduled job compares each account's `balance` with the sum of its Postings, inserts each mismatch into `ledger_discrepancy`, publishes a metric, never corrects. The alert rule comes with the alerting baseline.
- Why: it is what makes storing the balance twice safe ("how do you know your balances are right?"), and the table and grants already wait for it.
- Rejected: dropping the table and recording it deferred.
- Who: you.

**Flow:** `POST /v1/transfers` → `SendTransfer`, one transaction: `PostToLedger.mainBalanceId` ×2 → `lockWithWholeWallet(recipient, [sender's Main Balance], INR)` (`lock_timeout` 2s unless set; `FOR UPDATE ORDER BY id`; the wallet's ids read before and under the lock) → the use case checks balance, limits and the recipient's cap (`heldBy`) and, if one fails, records Declined with no entry → `JournalEntry.move` → `post`: `apply` in memory (never negative), insert entry and postings (deferred triggers check the sum at commit), `balance = balance + x RETURNING` compared with the snapshot → `transfer` row with `journal_entry_id`, outbox event. Display: `GetMyWallet` → `ReadLedger`, unlocked. Provisioning: `ProvisionWallet` → `OpenLedgerAccounts`.

### `wallet`

**Earlier rules applied:**
- S-37.1: `WalletConstraints` (every table's constraints, not wallet's) moves to a service-level `io…wallet.persistence`.
- S-37.3: the `Clock` bean moves to `wallet.shared.ClockConfiguration` (also a review nit).
- S-37.2: `KycEventListener.TOPIC` becomes `KycVerified.TOPIC`. S-37.5: it keeps its hand-written constructor (it builds the dispatcher), with a comment saying why.
- W-6 and S-37.21: converters for `wallet.status` (`WalletStatus`) and `timestamptz`. S-38.5: `WalletResponse.status` through an exhaustive switch.
- S-38.12: `ProvisionWallet` calls `OpenLedgerAccounts.forWallet`.

**Review findings:**
- L2: `GetMyWallet` runs REPEATABLE READ, so the wallet, both balances and the limit sums come from one snapshot (as `ReadActivity`).
- L7: `ProvisionWallet.provision` gets `@Transactional(MANDATORY)`; its javadoc already said "must run in a transaction".
- `WalletProblems` borrowing `OpenFundingResult.WALLET_NOT_PROVISIONED`: S-38.18.
- V5 has no backfill (a pre-V5 wallet has no Disputed account, so `/me` 500s): routed to deploy-readiness as "migrations assume a fresh database".

**S-38.16 Other features reach a Wallet through `wallet/protocol/FindWallet`,** not `wallet.persistence.WalletRepository`: `provisionedFor(customerId)` (the Wallet or `WalletNotProvisionedException`, the line four use cases repeated), `ofCustomer` (`Optional`, for `GetMyWallet` and `GetFunding`), `byId`, `byCurrentHandle`, `statusOf` (read after locking). ArchUnit: only `wallet..` uses `wallet.persistence`; `ownTableOnly` covers `wallet` and `handle`.
- Why: wallet is the kernel the other five features build on, and they were reaching into its repository: the same seam S-38.12 closed for the ledger. One class, since everything they need is a read.
- Who: you (protocol package); Claude (`FindWallet`, its methods, the rules).

**S-38.17 `MoneyResponse` moves to `io…wallet.shared.api`.** It is the API's money shape (ADR-0004), used by activity, transfer and funding; `shared` is where S-37.3's `ClockConfiguration` goes. `WalletResponse` and `LimitsResponse` stay in `wallet.api.dto` (only `/me`).
- Who: you (shared api package); Claude (`shared.api`).

**S-38.18 Split by what each is:** `WalletNotProvisionedException` → `wallet/protocol` (what `FindWallet.provisionedFor` throws); `WalletProblems` → `shared.api` (the HTTP answer every money feature gives), with its own `WALLET_NOT_PROVISIONED` constant instead of `OpenFundingResult`'s. Same string on the wire.
- Why: an HTTP problem code and a Temporal activity contract change for different reasons; equal strings are a coincidence, not a dependency.
- Who: Claude; you (agreed).

**S-38.19 Non-use-cases out of `wallet/usecase` (S-38.10's rule):** `LimitTierPolicy` → `wallet/policy/ChooseLimitTier.forVerified(KycVerified)`: a business decision rule, a bean so it can change, reading a published contract, so neither a use case nor pure domain; `policy` is also where `ShownTransfers` can go with transfer. `WalletUseCaseConfiguration` (only `HandleGenerator` left once the Clock leaves) → `wallet/config/HandleGeneratorConfiguration`: a `@Configuration` names what it wires, the one place a noun is right.
- Who: Claude (you asked for a recommendation).

**S-38.20 "No Wallet yet" is 409 `WALLET_NOT_PROVISIONED` everywhere, `GET /v1/wallets/me` included** (was a plain 404 `Problems.notFound()`).
- Why: `WalletProblems`' own javadoc argued it: a 404 reads as a wrong URL, and `/me` is the call the app polls while KYC finishes, the one place it most needs to tell "not yet" from "wrong". `GET /wallets/me/activity` already answered 409, so a GET answering 409 had precedent. RFC 9110's 409 is a conflict with the target resource's current state, which fits "your Wallet doesn't exist yet".
- Rejected: 404 with the `WALLET_NOT_PROVISIONED` code (REST-ier, but two statuses for one condition).
- Cost: the API docs and Bruno's `/me` before-KYC case change; a client branching on 404 there must switch.
- Who: you.

**S-38.21 Small:** W1 `WalletRepository.statusOf` returns `Optional`, `FindWallet.statusOf` throws (S-37.22); W2 a converter `limit_tier` → `LimitTierName` (S-38.9's reasoning); W3 Pots leave the `LimitsResponse.balanceCap` and `WalletResponse.mainBalance` javadocs (Main Balance and Disputed).
- Who: Claude; you (agreed).

**Flow:**
- Provisioning: kyc's `KycVerified` → Kafka → `KycEventListener` → inbox (a redelivery is skipped) → `ProvisionWallet`, one transaction: `ChooseLimitTier` → insert the wallet `ON CONFLICT (customer_id)` (a second event is a no-op) → claim a Handle `ON CONFLICT (handle)`, regenerated up to 5 times → `OpenLedgerAccounts.forWallet` → `WalletProvisioned` to the outbox → commit. Naming each `ON CONFLICT` column keeps `uq_handle_current_wallet` a failure, not a silent skip.
- Reading: `GET /v1/wallets/me` → `WalletController` (customer from the token's `sub`) → `GetMyWallet`, REPEATABLE READ: `FindWallet.ofCustomer` (none → 409) → `ReadLedger` ×2 → `ReadWalletLimits` → `WalletResponse`.
- For other features: `FindWallet`, and `WalletProblems.notProvisioned()` for the HTTP answer.

### `funding`, `dispute`, `transfer` (Claude's sweep)

You set the baseline in `activity` to `wallet` and asked Claude to sweep the last three packages against it, deciding structure itself and bringing you only behaviour, money and schema calls. Three read-only analyses (one per package), each finding spot-checked against the code before deciding.

**S-38.22 Protocols and port implementations (S-38.10's rule).**
- `ActivitySource` implementations move to their feature's `protocol`, named for the role: `funding/protocol/FundingActivitySource`, `dispute/protocol/DisputeHoldActivitySource`, `transfer/protocol/SentTransfersActivitySource`, `ReceivedTransfersActivitySource`. Activity calls them; they are what each feature offers it.
- Limit port implementations, same reasoning: `funding/persistence/FundingLimitTotals` → `funding/protocol/FundingLimitTotals` (it states which statuses count, a business meaning, not a row fact); `transfer/persistence/TransferWindowTotals` → `transfer/protocol/TransferWindowTotals`.
- `limit/protocol/FindLimitTier.named(LimitTierName)`: `ProvisionWallet`, `OpenFunding`, `SendTransfer` used `limit.persistence.LimitTierRepository` directly. `SendTransfer.recipientTier`'s skip-the-second-read optimisation goes (tiers are a handful of rows).
- `funding/protocol/FindFunding.byId(topUpId)` → `Optional`; `HoldForDispute` and `ResolveDisputeHold` stop using `funding.persistence.FundingRepository`. `FundingNotFoundException` moves to `funding/protocol` (dispute throws and catches it), as S-38.18 did for `WalletNotProvisionedException`.
- S-38.16 amended: `FindWallet.byId` returns `Wallet` and throws `IllegalStateException` (Wallets are never deleted). All three callers (`FundWallet`, `HoldForDispute`, `ResolveDisputeHold`) threw that themselves; their `walletOf` copies go.
- ArchUnit: no class outside a feature uses its `persistence` package (one rule for every feature, replacing the per-table ones), plus `ownTableOnly` for `wallet` and `handle`.
- Who: Claude.

**S-38.23 Outbox mappers get a `outbox` role package; names stay.** `funding/outbox/FundingEvents`, `dispute/outbox/DisputeHoldEvents`, `transfer/outbox/TransferEvents`, public now that the use cases are in another package. The class names already say their job (the events of X); the package says the role. The three copies of `AGGREGATE_TYPE = "wallet"` (and `ProvisionWallet`'s) become one `shared.outbox.WalletAggregate.TYPE`.
- Rejected: verb names (`MapTransferEvents`) for a static mapper; renaming without a gain.
- Who: Claude.

**S-38.24 `ShownTransfers` → `transfer/policy/TransferVisibility`,** holding the one `resourceOf(TransferWithParties)` that `GetTransfer` and `ShownTransfers` each copied; `GetTransfer` uses it too. `ReceivedTransfersQuery`'s javadoc stops calling its `status = COMPLETED` filter "the VIEW_TRANSFER rule": it is a fact the partial index serves; the policy still decides every row.
- Who: Claude.

**S-38.25 Exceptions:** `FundingMismatchException` → `funding/usecase/exception`; dispute's three (`Conflict`, `NotFound`, `Mismatch`) → `dispute/usecase/exception`.
- Who: Claude.

**S-38.26 Persistence returns facts (S-37.22):** `FundingRepository.settle` and `DisputeHoldRepository.resolve` lose their "still PENDING/HELD" guards: the domain only produces settled values, and the `WHERE status = …` plus the boolean already cover it. The duplicated "left Pending under its own row lock" check in `FundWallet` and `CancelFunding` becomes one helper in the use cases' package.
- Who: Claude.

**S-38.27 R7 (IllegalArgumentException non-retryable), fixed:** the funding and dispute adapters parse the request in its own step, and only that step's `IllegalArgumentException` becomes `INVALID_*_REQUEST`. Anything the use case throws propagates and Temporal retries it, as the adapters' javadoc already claimed. Their duplicated `failure(...)` and `amountOf(...)` become one `shared/temporal/ActivityRequests` (parse) and `NonRetryable.failure(cause, type)`.
- Why: a missing ledger account or a currency bug inside the transaction is not a bad request; answering it as one stopped retries and hid an invariant breach.
- Who: Claude (the review's fix direction).

**S-38.28 `OpenFunding.replay` answers a CANCELLED Funding explicitly.** It said `Opened` for anything not DECLINED, so a re-run Open Funding after a Cancel would tell the workflow to charge the card. Now an exhaustive switch: PENDING/COMPLETED → `Opened`, DECLINED → `Declined`, CANCELLED → non-retryable `FUNDING_CANCELLED`, the broken-invariant failure `FundWallet` already uses.
- Who: Claude (unreachable in the normal workflow; fail loudly rather than charge).

**S-38.29 A FROZEN or CLOSED sender gets `WALLET_SENDER_NOT_OPEN`, not the Transfer Maximum reason** (review L7). The maximum moves into `TransferChecks.firstFailure`, after the sender status, under the locks; `beforeLocks` and `SendTransfer.checkBeforeLocking` go.
- Why: the first reason a sender sees should be the one that is true of them. Cost: an over-maximum Transfer now takes its locks before declining (milliseconds, and such requests are rare).
- Who: Claude.

**S-38.30 Domain (W-2 / S-37.19):** the "if and only if" checks split into plain checks with their own messages: `Funding` (three), `DisputeHold` (three, including the `held ? … : …` one), `Transfer` (two), `TransferDecline` (one).

**S-38.31 Wire strings (S-38.5, extended to every wire):** exhaustive switches instead of `.name()` in `FundingResponse`, `TransferResponse`, `TransferDeclinedProblem`, the three event mappers, the activity reasons and the Temporal adapter results. `FundingDeclineReason` gets one shared mapping used by all of them.

**S-38.32 Converters (W-6, S-37.21):** `status` and `decline_reason` columns of `funding`, `transfer`, `dispute_hold` get enum converters, `currency` and `timestamptz` as already decided; the `declineReason(...)`, `settledAt(...)`, `resolvedAt(...)` helpers and every `valueOf`/`.name()`/`Timestamps.toColumn` in the three repositories go.

**S-38.33 Redundancy and small fixes:**
- `TransferDeclineReason.side()` and `Side` go (no main use; `SenderDeclineTest` lists the recipient reasons itself).
- `TransferNote.MAX_CHARACTERS` and `Transfer.decline()` become private.
- `SendTransfer`'s `decline`/`complete` share one `record(transfer, event)` tail.
- `FundingActivitiesAdapter`'s unused `catch (WalletNotProvisionedException e)` → `_`.
- Lombok: the utility classes' private constructors become `@NoArgsConstructor(access = PRIVATE)`; `TransferController` uses `access = PACKAGE` like every other bean.
- Javadoc: `requireCurrency` mentions in `FundWallet` and `SendTransfer`, `TransferChecks`' `wouldExceed` link, `OpenFunding`'s step list (amount and currency checks), Pots in `ActivitySource` and `ActivityItem`. Applied migrations (V3's Pots comment) are left alone.
- Kept on purpose: `ResolveDisputeHold`'s two entry points (one use case, two symmetric outcomes); `Funding.decline`'s `limitValue` (the domain invariant needs it); the ignored `ActivityFilter` parameters (the port's shape, explained in place); `SendTransfer`'s fail-fast amount and self-transfer checks ahead of the locks (commented as such).

**S-38.34 R6: a PENDING Funding older than 1h raises a metric and an alert, and an admin endpoint cancels one** after the operator checks Stripe. The payment window is 5m, so an hour-old PENDING means its workflow is gone. The alert rule itself comes with the alerting baseline (R17).
- Rejected: an auto-expiry sweeper (a charged card would be cancelled silently, caught only by the next day's Stripe reconciliation); alert only (no ops path but SQL).
- Who: you.
- **Corrected 2026-12-07 (you): `ops`, not `admin`.** ADR-0010 keeps `admin` read-only ("moves no money") and gives money-state actions to `ops`; cancelling a Funding is one. `POST /v1/ops/fundings/{id}/cancel`, code `WALLET_OPS_ONLY`. Rejected: amending ADR-0010 so admin takes one action; deferring the endpoint. Claude found the conflict while building.

**S-38.35 Three migrations in wallet's batch:**
- A unique index on `dispute_hold (funding_id)`: one dispute per Funding (R7, the unbounded total). Stripe allows one dispute per charge, and a top-up is one charge.
- `transfer` snapshots `sender_customer_id` and `recipient_customer_id` (immutable, like the handles), backfilled from `wallet`; `TransferParties` stops joining `wallet`'s table.
- A partial index `funding (wallet_id) INCLUDE (amount) WHERE status = 'PENDING'` (M1): `pendingTotal` stops scanning a wallet's whole funding history on every Transfer, top-up and limits read.
- Rejected for the second: a batch `FindWallet` lookup per list page (an extra round trip on every Activity page).
- Who: you (all three); Claude (recommended).

**S-38.36 `ActivityPaging` moves to `activity/protocol`; S-38.4 amended.** It is part of the contract for implementing an `ActivitySource`, so it sits with the port, and the "no feature uses another's persistence" rule holds without exceptions.
- Who: you.

**Not changed, routed:** the Handle-existence oracle (404 on an unknown Handle) is the trade-off already decided in `TransferChecks`; a per-customer rate limit on `POST /v1/transfers` goes to the gateway.

## S-39. Walkthrough: payment-service (2026-12-07)

payment-service package by package, smallest first (your rule): root → `stripe` → `reconciliation` → `dispute` → `topup`. `topup` comes last and holds S-30 (R1–R3), and the wallet review's open item: payment's Top-up isn't told when ops cancels a stale Funding (S-38.34). Tests and docs skipped (you).

### Root package

Earlier decisions, applied:
- **P-1 (S-37.1)** `PaymentConstraints` (every feature's tables, and the outbox) moves to a service-level `io…payment.persistence`.
- **P-2 (S-37.21, W-6)** jOOQ converters (`timestamptz` → `Instant`, `currency`, the enum columns) apply to each repository as its package comes up.
- `PaymentOps` stays at the root, as `WalletOps` and `ReportingAdmin` do.
- The decision-log ids in `PaymentConstraints`' comments go with the main-wide id cleanup, not this batch.

**S-39.1 The service's `package-info` names all three jobs:** top-ups (a Temporal saga per top-up, funding the Wallet through wallet's activities), disputes (Stripe's dispute webhooks, holding and settling money through wallet), and the nightly reconciliation against Stripe's statement.
- Why: it described only top-ups; a reader would miss two-thirds of the service.
- Who: you.

### `stripe`

Earlier decisions, applied:
- **P-3 (Lombok)** `StripeCalls` and `StripeWebhooks` take `@NoArgsConstructor(access = PRIVATE)` instead of hand-written private constructors.

At your request this segment went one file at a time, starting from the whole flow (top-up, refund, dispute, nightly check). The package only translates between Stripe and us; the decisions live in the features.

Kept (you): `StripePaymentGateway` as it is: thin SDK calls. That covers the `StripeCall` wrapper, a `Supplier` that may throw the SDK's checked `StripeException`, so the never-retry/retry rule is written once rather than in ten `try/catch`es. It also covers `refund`'s two refusals read as answers ("already refunded" → adopt it; "charge disputed" → `ChargeDisputedException`, I-23.4).

**S-39.2 A `payment_intent.*` webhook whose object isn't a PaymentIntent alerts and answers 200,** instead of the unchecked cast in `StripePaymentEvents` (`instanceof` check). The same goes for the dispute endpoint, where a dispute type without a Dispute today falls quietly into `OtherEvent`.
- Why: the cast would throw, answer 500, and Stripe would resend for three days, failing each time. Quietly ignoring it would hide it. No money is lost either way: when the payment window ends the workflow asks Stripe itself (the cancel answers "already succeeded").
- Rejected: crash as now; ignore as `OtherEvent`.
- Who: you (`instanceof`, alert); Claude (the dispute side, the same rule).

Reviewed, no change (you): `StripeDisputeEvents.status`, Stripe's ten dispute statuses folded into our five (S-22.6), an unknown one null for a human; `StripeDisputeProvider`.

**S-39.3 A refund in `requires_action` is PENDING everywhere;** I-23.4's "a broken invariant" is amended. `StripePaymentGateway.refundOf` stops throwing on it and agrees with `StripeStatement.refundStatus`; the webhook side already waits for an outcome.
- Why (you): `requires_action` means the Customer has something to do, not us, so it is waiting, not broken. The two files disagreed; card refunds never reach it, so it costs nothing today.
- Rejected: an error in both (the nightly check would fail on it); leave them different.
- Who: you.

**S-39.4 `stripe` splits by the feature each class serves:** `stripe.topup` (`StripePaymentGateway`, `StripePaymentEvents`), `stripe.dispute` (`StripeDisputeEvents`, `StripeDisputeProvider`), `stripe.reconciliation` (`StripeStatement`); `StripeCalls`, `StripeWebhooks`, `StripeConfiguration`, `StripeProperties` stay at the `stripe` root.
- Why (you): ten files for three features side by side; each feature's adapter now sits apart.
- Cost: the shared classes and the methods the sub-packages call become public (today package-private). `StripeStatement` reads the dispute status mapping (`StripeDisputeEvents.status`), so that mapping becomes public, or moves to the root; Claude's call at build time.
- Rejected: keep it flat.
- Who: you.

### reconciliation

**S-39.5 A failed day's run retries as a whole, with backoff, before a human is paged.** The day's child workflow (`ReconciliationWorkflow`) gets a Temporal retry policy: 4 attempts, 30 min → 1 h → 2 h apart, each attempt keeping its own 2 h of step retries (`GIVE_UP_AFTER`); about 8–10 h in all. `ReconciliationAlerts.failed` fires only on the last attempt (`Workflow.getInfo().getAttempt()`), so a failure that heals itself pages no one. A rerun starts the day from scratch: findings are keyed, so repeating pages is harmless, and nothing resumes from a cursor. A day still retrying when the next night starts is left to that run, as today.
- Why (you): our own systems can fail; today a day whose second look also fails is never checked again on its own, and the dead man's switch doesn't see it (later days keep finishing).
- How: Temporal counts attempts; `reconciliation_run`'s finish time stays the record of a good run. No new table, no "find failed runs" query.
- Rejected: two alerts then a human reruns by hand (today); a separate sweep of unfinished runs (a second retry mechanism next to Temporal's).
- Who: you (backoff, then a human after N); numbers by Claude, accepted.

**S-39.6 A page of our records is 10, not 25** (`ReconcileDay.RECORDS_PAGE`), so one attempt fits its time limit even when Stripe is slow: at most 20 calls × 8 s read timeout ≈ 2.7 min, inside `ONE_ATTEMPT` (5 min). At 25 records the worst case (50 calls ≈ 6.7 min) overran it, so a slow-but-working Stripe would kill every attempt and fail the day.
- Cost: more, smaller steps per day; nothing for a nightly job.
- Rejected: `ONE_ATTEMPT` of 10 min (a hung page noticed later); activity heartbeats per record (Temporal code inside the use case).
- Who: you.

**S-39.7 Us → Stripe checks the Top-ups created *or changed* that day,** not only created. `TopUpRecords.createdBetween` becomes a keyset page of Top-ups whose `created_at` or `updated_at` falls in the day, ordered by id; a new migration indexes `top_up.updated_at` (V1–V10 untouched). Disputes get the same (`openedBetween` → opened or changed that day, on `dispute.updated_at`): a dispute's status moves weeks after it opens, often with no money line at Stripe.
- Why (you): a Top-up our side moves late (a refund retried from REFUND_NEEDS_ATTENTION, an ops REFUNDED_MANUALLY, or a bug) with no matching movement at Stripe was never looked at again: Stripe → us sees only money that moved; us → Stripe saw a record only on its creation day's two looks.
- Cost: an index on `updated_at`; a Top-up changed on a later day is checked again that day (a finding is keyed by the day it was found, so it may show under the later day too).
- Rejected: created only (today).
- Who: you (top-ups); the dispute extension is Claude's, same rule.
- Build check: every state move must stamp `updated_at` (the guarded `UPDATE` in each repository).

**S-39.8 A Stripe refund on a Top-up in REFUND_NEEDS_ATTENTION stays a mismatch** (`Expected.refund` → NONE, unchanged). Its comment "never made one" is wrong and is rewritten: the state is also entered from REFUNDING (S-21.14), where Stripe may have made the refund before the step recording it broke.
- Why (you): the human holding it may be about to settle by hand (REFUNDED_MANUALLY); a refund Stripe already made would pay the Customer twice. The alarm tells them first.
- Rejected: MAY_ARRIVE ("in progress", no alarm).
- Who: you.

**Kept (you):** the rules stay split by direction (`StatementLineCheck` Stripe → us, `RecordCheck` us → Stripe), each covering Top-ups and Disputes. Regrouping by record (`TopUpCheck`, `DisputeCheck`) was offered and declined: "not a big piece of logic".

**Not walked (you, 2026-12-12):** the rest of `reconciliation` (`RecordCheck`, the remaining small domain types, `ReconciliationRepository`, `ReconciliationAlerts`, the activities) and the whole `dispute` package. The two directions were the last thing needed; the walkthrough goes on to `topup`. Only the rules already decided (P-1, P-2, Lombok, `usecase` holds only use cases) apply to them at build.

### topup

Walked from the workflow outward (2026-12-13): `TopUpWorkflowImpl.run()` as the saga skeleton first, then its helpers in story order (`PaymentSettlement` → `FundingRelease` → `RefundCompensation` → `RefundAttention`). The stale-Funding item (S-38.34) is asked after them.

**S-39.9 A payment still processing re-alerts every 24 h, like the other stuck waits.** `PaymentSettlement` alerted once, after `StatusPolling`'s 10th check (about 5 h in), then checked hourly in silence for ever. It now alerts again every `RefundAttention.REMINDER` (24 h) while Stripe still says processing, as `FundingRelease` and `RefundAttention` already do. Checking goes on unchanged.
- Why (you): one rule for every wait that may never end; a payment silent after its one alert is a charge nobody watches.
- Rejected: the single alert.
- Who: you.
- Also applied (Claude, by the same rule): a refund still pending in `RefundCompensation.awaitOutcome` had the same single alert after the 10th check; it re-alerts every 24 h too.

**S-39.10 On the cancel and fail paths, the Top-up row moves first and the Funding is released after.** In `run()`, `topUps.cancel(id)` / `topUps.fail(id)` come before `saga.compensate()`. A release stuck for days (`FundingRelease`'s alert loop) otherwise left the row at AWAITING_PAYMENT though Stripe's payment was already cancelled, inviting a payment that can no longer be made. The Top-up's state describes the payment; the reservation is the Funding's, which stays PENDING until released and is watched by the stale-Funding alert (S-38.34). The refund path is unchanged: `RefundCompensation` moves the row itself.
- Why: on these paths nothing was charged, so CANCELLED / FAILED is true the moment Stripe answers; a stuck release costs only limit headroom, already alerted.
- Cost: while a release is stuck, a new top-up may be refused on the limit while the old one reads CANCELLED.
- Rejected: keeping the order (your first concern: the customer might read CANCELLED as "restored"; answered by the two rows describing different things).
- Who: you, after Claude's recommendation.
- Build note (Claude): the reorder changes the workflow's command order, which a running history would replay as non-deterministic. No environment runs top-up workflows yet (deploy comes after the gateway), so no `Workflow.getVersion` guard is added; the old #53 guard stays as it is.

**S-39.11 The workflow's 30-day watch for a late refund failure is dropped** (amends S-21.6). The workflow ends at REFUNDED once the saga is done. A refund that fails later (up to 30 days, Stripe) is recorded by the webhook on the closed workflow, which already moves REFUNDED → REFUND_FAILED (S-21.10; now from day 0, not after day 30), and a lost webhook is flagged by reconciliation (`Expected.refundFailure(REFUNDED)` = MAY_ARRIVE: in flight on the first look, a mismatch on the second).
- Why (you): webhook and reconciliation are enough; the watch was a third net for the same case.
- Cost: a lost `refund.failed` leaves the row REFUNDED until a human acts on the reconciliation finding (up to two nights), instead of the workflow's last look at day 30.
- Rejected: keeping the watch.
- Who: you.
- Build (Claude): remove `watchForLateFailure`, `LATE_FAILURE_WINDOW` and the `succeeded` field; rewrite the comments that mention the watch (`Expected`, `HandlePaymentEvent`, `TopUpWorkflow`, `TopUpState`) and the refund workflow tests. One gap to close: a `refund.failed` that arrives while the workflow is still open after the refund (e.g. a release still retrying) is a signal into `RefundNews` that nobody reads. So before the workflow ends, a failure already heard for the succeeded refund is recorded (`refundFailedAfterSuccess`, kept for this) with its alert. No wait, just a check of what was heard.

**S-39.12 Manual settlement checks Stripe for a refund first, so nobody pays twice.** A refund can break after Stripe has made it (S-39.8); an operator who then pays by bank transfer and presses manual-settlement pays the Customer twice, and reconciliation can't tell (`Expected.refund(REFUNDED_MANUALLY)` = YES, since a settled Top-up may carry a failed Stripe refund).
- Shape (Claude): `SettleTopUpManually` asks Stripe, before either path (held refund or REFUND_FAILED), for the refunds on the Top-up's PaymentIntent: a new port method `PaymentGateway.refunds(paymentIntentId)` (Stripe's refund list, filtered by `payment_intent`). Any refund SUCCEEDED or PENDING → 409 with its `re_` id, the row untouched: for a held refund "use refund-retry, which adopts it"; for REFUND_FAILED (a refund made in Stripe's dashboard after the failure) the operator records it by hand. Only none, or only failed/cancelled ones, lets the settlement go on. Done in the use case, not the workflow: a held workflow changes nothing while it waits, so the check can't go stale before the Update lands. Stripe unreachable → 503, never a settlement unchecked.
- The ops alert's text adds "check Stripe first".
- Why (you): the same rule as S-39.8: nobody pays twice.
- Rejected: adopting a found refund as REFUNDED from the manual button (the operator asked for something else; retry already does that); trusting the operator alone.
- Cost: one more Stripe call per manual settlement, and one new port method.
- Who: you; shape Claude's.

**S-39.13 A Top-up whose workflow died is recovered with Temporal's Reset, from an ops `recover` button** (closes the wallet review's open item: payment's Top-up isn't told of an ops stale-Funding cancel, S-38.34). A workflow dies only when terminated by hand, failed by a bug, or with Temporal's database lost; a crash or an outage only pauses it. It leaves its Funding PENDING and its Top-up stuck: CREATED (nothing at Stripe), AWAITING_PAYMENT (a payment still open: the Customer could pay with nobody listening) or PAID (charged, the Wallet never funded).
- Shape: `POST /v1/ops/top-ups/{id}/recover` (ops only, like refund-retry and manual-settlement) → a `RecoverTopUp` use case → `TopUpSaga.recover(id)` → Temporal's ResetWorkflowExecution on the Top-up's workflow id, to its last completed workflow task, signals reapplied (the default). The new run replays the history without calling Stripe or wallet again, then carries on with the current code: the window's cancel for an unpaid one, FundWallet for a paid one, and the saga's normal undo if a step says no. Only a run that closed failed, terminated or timed out is reset; running or completed → 409.
- Runbook: a bug-killed run is reset only after the fix is deployed. The stale-Funding alert points ops to `recover`; wallet's cancel button stays a last resort (pressed first, a recovered PAID run is declined by wallet and refunds instead of funding: nobody is harmed).
- Why (you): a native feature that fixes any half-done workflow with no new saga logic.
- Not covered (known gap): Temporal's database lost. No history means nothing to reset; reconciliation flags the affected Top-ups and ops settles them by hand.
- Rejected: a separate cleanup workflow that only undoes (your first proposal; it would refund a Customer who paid to top up); our own "resume from the row's state" entry into `run()` (covers a lost database too, but new saga logic and tests for a disaster case).
- Correction (Claude, 2026-12-24): "to its last completed workflow task" is right only for a terminated or timed-out run. A run failed by a step that broke has that step's failure in its history before that point, so the new run would replay the failure and die again. For a failed run, reset to the workflow task that scheduled the broken activity (the `workflowTaskCompletedEventId` on its ActivityTaskScheduled event), so the step is called again. Safe: every step is idempotent.
- Build check (Claude): a real reset test against a running Temporal, including a run failed by a broken step (the step must be called again) and a run reset while the payment window's timer is pending (a forum report says a reset can hang on pending timers).
- Who: you, from Claude's comparison.

**S-39.14 A late webhook agrees with the row if the row's state is the event's own state or one that can follow it in the state diagram.** `HandlePaymentEvent` judged a webhook that arrives after the workflow closed against short lists (payment succeeded → PAID, FUNDED; refund succeeded → REFUNDED), so a late "payment succeeded" on a Top-up that closed REFUNDED, or a late "refund succeeded" on one that later became REFUND_FAILED, alerted "contradicts" though nothing was wrong. Stripe retries undelivered webhooks for up to 3 days and doesn't promise order, so these happen.
- Shape (Claude): each event names its state (payment succeeded → PAID, cancelled → CANCELLED, refund succeeded → REFUNDED, refund failed → REFUND_FAILED); a new `TopUpState.isAtOrAfter(TopUpState)` walks the existing transition table (`next()`), so the diagram stays the one source of truth. The four `AGREES_WITH_*` sets go. The refund checks still require the event's `re_` to be the row's.
- Correction (Claude): not "less than" in a line but "reachable" in a graph: FUNDED and REFUNDED both follow PAID, neither follows the other, so a late "refund succeeded" on a FUNDED row still alerts, rightly.
- Why (you): states come in levels; a later state already contains the earlier news.
- Who: you.

**S-39.15 A Top-up workflow that dies on a broken step alerts at once.** A step failing non-retryably where nothing holds it (e.g. `topUps.paid` finding the row in a state it didn't expect) fails the workflow with only a WARN. The first alarm was the stale-Funding alert, up to an hour later, with the card possibly charged.
- Shape (Claude): one catch around the body of `run()`: on an `ActivityFailure`, log an ALERT with the Top-up id, the step and its cause, and "fix the cause, then `recover`" (S-39.13), then rethrow so the workflow still fails. It covers every such step, not only state conflicts. Steps that already hold or compensate (the refund; S-30.1, S-30.2) never reach it.
- Not covered: a run terminated by hand, since no workflow code runs then. The stale-Funding alert stays as the net for that.
- Runbook: for a state conflict, the row is put right before `recover`; otherwise the step breaks again and alerts again.
- Why (you): it is an inconsistency, so a human should know immediately.
- Who: you (alert at once); Claude (where).

**S-39.16 A manual settlement records who settled it and the payment's reference, on the Top-up's row.** Settling means money was sent outside FlowPay, yet the request had no body: the row said only REFUNDED_MANUALLY, the audit line names the operator but not the Top-up, and the bank transfer's reference was kept nowhere.
- Shape (Claude): the request takes a required `reference` (the bank transfer's); a new migration adds `settled_by` (the operator's id, from the token, never the body) and `settlement_reference`, both set exactly when the state is REFUNDED_MANUALLY (a check constraint). `updated_at` is when. For a held refund they travel in the workflow's Update and its `refundedManually` step, since the workflow is the row's writer. Not shown to the Customer.
- Repeats: the same reference answers 200 as before; a different one → 409, so a second transfer is noticed instead of hidden.
- Why: compliance (you), and evidence if the Customer says they were never paid or opens a dispute (Claude).
- Cost: a migration, a request body, and the Update's signature.
- Rejected: only who settled it (doesn't show which payment repaid them).
- Who: Claude proposed, you agreed.

Earlier decisions, applied to `topup.usecase` (no new decision):
- The service's `Clock` bean moves from `TopUpUseCaseConfiguration` to `payment.shared.ClockConfiguration`, as in kyc, wallet and reporting: reconciliation and disputes use it too.
- `usecase` holds only use cases: `TopUpTracing` → `topup.tracing`; `TopUpProperties` and its `@Configuration` → the `topup` root, like reconciliation's.

**S-39.17 `POST /v1/top-ups` with Temporal unreachable answers 503 `TEMPORARILY_UNAVAILABLE` with `Retry-After`, and the row stays CREATED.** The failure was unhandled, so the app got a generic 500, beside `PAYMENT_TOP_UP_FAILED`'s 500 that needs the opposite reaction (a new key). 503 means "same request, same key, later"; the detail says nothing was charged. A retry finds the row and starts the workflow, or joins it if it had started after all.
- Shape (Claude): `startOrAttach` throws `TopUpSaga.UnavailableException` like the saga's other calls, and `TopUpExceptionHandler` answers it. Nobody retries → a CREATED row with nothing charged or held (S-19.3), or, if the workflow did start, the payment window cancels it and releases the Funding.
- Alert: one alarm for "Temporal is unreachable", not one per request, and run outside Temporal, since the stuck-step alerts (S-30.3) come from inside workflows and go silent in exactly this outage.
- Why (you): nobody can know how long Temporal will be down, so neither holding the request nor a 202 is honest; answer 5xx, alert on the infrastructure, let the Customer retry later.
- Rejected: marking the row FAILED (your first idea). "Unreachable" doesn't mean "not started": if only the reply was lost, the running workflow finds FAILED, hits a state conflict and dies. It also makes a second writer of the row.
- Build check (Claude): how long the Temporal client retries before giving up; the 503 must come within the 10 s start wait.
- Who: you (5xx, alert, retry later), Claude (503, the row stays CREATED).

Applied to `topup.api` (S-38.31): `TopUpResponse.state` gets an exhaustive switch to wire strings instead of `.name()`.

**S-39.18 A payment found without its webhook is counted, and 3 within an hour raise one alarm: "Stripe's webhooks aren't reaching us".** A wrong signing secret refuses every real webhook with a 400 and only a WARN (a missing one already alerts). Top-ups still go through, but each waits out its 5-minute window until the cancel call answers "already paid", and nobody is told why.
- Shape (Claude): in `PaymentSettlement`, SUCCEEDED learned from Stripe's answer with no `paymentSucceeded` signal heard → a WARN and a replay-safe counter. The alarm text: check the signing secret and the endpoint in Stripe. One case alone can be innocent (paid in the window's last second), hence 3.
- Covers every cause: wrong secret, wrong URL, an endpoint disabled at Stripe. A stranger can't trigger it: it takes a real payment at Stripe.
- Bad signatures stay a WARN: the path is public, so alerting on them would let any stranger set off the alarm. A bad signature never touches a workflow or its timer.
- Limits: it speaks up only after a few Customers have waited, and it watches the top-up endpoint only (the dispute endpoint has its own secret). The repo has no alert rules yet, so the batch builds the counter; the rule comes with the deploy's monitoring, like S-39.17's.
- Rejected: our own API key (your idea; Stripe can't send a custom header, a key in the URL ends up in logs, and the signature already is that key, never sent); alerting on bad signatures from Stripe's published IPs (a list to keep current, and it misses webhooks that never arrive).
- Who: Claude proposed, you agreed.

Applied to `topup.api` (S-35.13, one controller per resource): `ManualSettlementController` and `RefundRetryController` become one `TopUpOpsController`, which also takes S-39.13's `recover`, like `DisputeOpsController`. Paths don't change.

Applied to `topup.domain` (no new decision):
- S-39.14's `isAtOrAfter` must remember the states it has visited: REFUNDING and REFUND_NEEDS_ATTENTION lead to each other, so a plain walk never ends.
- `TopUpState`'s constants go in story order (CREATED first): the reversed order was needed only when the table was a constructor argument. Its CANCELLED and FAILED comments stop saying the Funding is already released (S-39.10).

**S-39.19 Known gap, left as it is: a DISPUTED Top-up whose dispute we win can't record its refund.** The Wallet declined after the charge, the Customer disputed before our refund, and we won: we owe them the money, and the dispute's alert says so, but DISPUTED is final. A refund from Stripe's dashboard raises a "contradicts" alert and a reconciliation flag, and manual settlement answers 409.
- Why (you): disputes are a side feature, not the core of this project. Claude agreed: it takes three rare events in a row, and a human is told to refund; only our record is wrong.
- If it is ever built: DISPUTED may move to REFUNDING or REFUNDED_MANUALLY once the dispute is won.
- Who: you.

**Walkthrough complete (2026-12-24).** `persistence` and the last workflow files brought no new decision. Not walked, by your choice: all of `dispute`, and the rest of `reconciliation`. **To build** on `m4/payment-walkthrough`, stacked on `m4/wallet-walkthrough`: S-30, S-39.1 to S-39.18, P-1 to P-3 and the "applied" items above.

---

## S-40. API gateway (2026-12-24)

The last big piece before deploying. Steps 1 to 3 of 6 are built (I-43); the steps are in `build/gateway-plan.md`.

```
Internet → Caddy (443) ─ /                     → Angular files
                       ─ /api, login, webhooks → gateway → services
                       ─ auth.<domain>         → Keycloak
```

**S-40.1 The gateway is Spring Cloud Gateway, one copy, routing by path to services found through Docker's internal DNS.** Every path is listed; an unlisted one is a 404.
- Rejected: Eureka (on one server, Docker's DNS already resolves the names). Kong, Traefik and a bare Nginx were named as options and not pursued.
- Variant (Claude): the servlet one (Server WebMVC), like our other services, and because its rate limiter doesn't need Redis.
- Who: you (Spring Cloud Gateway, no Eureka), Claude (variant).
- Src: [docs](https://docs.spring.io/spring-cloud-gateway/reference/spring-cloud-gateway-server-webmvc/filters/ratelimiter.html).

**S-40.2 The gateway does routing, sessions, token checks, rate limits, timeouts and breakers, tracing and request logs. The test for each job: does it need to know what a Transfer or a Wallet is? If so, it stays in the service.**
- Kept out: transfer limits (a domain rule, you); combining several services' answers (you: "gateway routes, not processing"); retries (you asked why it would. Claude: after a timeout it can't tell whether the money moved; the client or Temporal knows what is safe to repeat).
- It never logs tokens, cookies or request bodies.
- Interview: *"What belongs in an API gateway?"*

**S-40.3 The browser gets only a random session id in an `HttpOnly` cookie; the gateway holds the tokens and adds `Authorization: Bearer` to each forwarded request (the "backend for frontend" pattern).** Services don't change and still check every token (S-6.1 stands).
- Rejected: tokens in JavaScript or `localStorage` (a malicious script can steal them). The JWT itself in an `HttpOnly` cookie (your first idea, and a legitimate design): the refresh token would sit in the browser too, a copied JWT works until it expires, and we would write the cookie and refresh handling ourselves, while Spring already does this one.
- Learned on the way: `HttpOnly` stops page scripts reading a cookie; it doesn't stop faking, since anyone can send any cookie with curl. A JWT's signature, or a session id too random to guess, stops faking.
- Cost: cookies are sent automatically, so CSRF protection is needed (`SameSite` plus a CSRF token). A malicious script on our page can still send requests while it is open. The gateway now keeps state.
- Who: agreed.
- Interview: *"Where does a browser app keep its tokens?"*

**S-40.4 Sessions, tokens and rate-limit counters live in the gateway's memory. No Redis.**
- Why (you): nothing else uses Redis, and we don't do distributed caching, so it would be infrastructure for one feature. Your pick for the store: Caffeine.
- Tokens are kept per session, not per user, so logging out on one device leaves the others alone (Claude). Everything expires, so memory doesn't grow.
- Cost: a restart ends every session (~~Keycloak's own cookie often makes logging in again a redirect~~ the password is always asked again, S-40.11) and resets the counters. Only one gateway can run. A second copy is the point where Redis earns its place.
- Amended 2026-12-24 (you, in the step 3 talk): the tokens sit in the HTTP session itself, next to who is logged in, through Spring Security's own session-backed store. Caffeine keeps only the rate-limit counters.
  - Why: work with Spring Security, not around it. One box means logout and expiry remove the tokens with the session, and the new session id at login needs no handling.
  - Rejected: a separate Caffeine cache keyed by session id (a second lifetime to keep in step, and a key that changes at login); Spring's default store (per user, so two devices overwrite each other, and never emptied).
- Interview: *"When would you add Redis?"*

**S-40.11 A login ends after 10 minutes unused, and after 1 hour in total (step 3 talk, 2026-12-24).** The idle clock restarts on every request; the total doesn't.
- Why (you): it moves money, like a banking app, so 5 to 10 minutes idle, and 1 hour in total. 10 rather than 5 (Claude): a card payment may spend up to 5 minutes at the bank's page.
- The total limit is what stops an active thief: with an idle limit alone, a stolen cookie that keeps being used never expires.
- How: the servlet container's session timeout for idle; Keycloak's session maximum for the total, so the first refresh after the hour fails and ends our session (up to 5 minutes late, the access token's life). Keycloak's idle limit is about 15 minutes, since it sees the user only when a token is refreshed. The gateway always sends `prompt=login`; without it, Keycloak's cookie would let an expired user back in without a password.
- ~~To test while building: whether logging in again within the hour starts a new hour in Keycloak or continues the old one. If it continues, the gateway must keep the total itself.~~ **Tested 2026-12-24 on Keycloak 26.8.1: it continues.** With the limit shortened to 24 s, a login repeated in the same browser after 14 s was cut off 10 s later. So the gateway keeps the hour itself (I-43.13), and Keycloak's maximum isn't set.
- Interview: *"Your access token lives 5 minutes and the session 10. What happens at minute 6?"*

**S-40.12 Logout ends all three: the gateway's session, the cookie, and Keycloak's session (step 3 talk, 2026-12-24).** The gateway asks Keycloak directly, with the refresh token.
- Why all three (you): the gateway's session is the one that counts; the cookie is tidiness; Keycloak's makes the refresh token worthless.
- Why directly (Claude, while building; differs from what the talk assumed): Spring's ready-made logout sends the browser to Keycloak with the ID token in the URL. No token should reach the browser, and our services would accept that one (S-40.14).
- If Keycloak doesn't answer, the logout still succeeds here, and its session ends by itself after 15 unused minutes.
- Cost: about 30 lines of our own instead of Spring's handler.
- Limit: an access token already forwarded stays valid for its 5 minutes, but it never left our servers.
- Who: you (all three), Claude (how).
- Interview: *"What has to happen on logout?"*

**S-40.13 CSRF: a `SameSite=Lax` cookie plus a token that must come back in a header (step 3 talk, 2026-12-24).** The gateway puts a random value in a cookie our JavaScript can read, `XSRF-TOKEN`; every write in a session must repeat it in `X-XSRF-TOKEN`.
- Why it works: another site can make the browser send our cookies, but can't read them, so it can't fill in the header. Angular's HTTP client does it by itself.
- Why not `Strict`: it isn't sent on the redirect back from Keycloak, so the login couldn't be matched to its start. `Lax` alone already stops most cross-site writes; the token covers the rest, such as a hostile page on a sibling subdomain.
- Rejected: two session cookies, `Lax` for browsing and `Strict` for critical actions (you had heard of it). The token already covers those writes, and a second cookie is a second session state to keep right. What banks add for critical actions is step-up: asking for a PIN again, like UPI. That is a feature of its own, not planned.
- Who: agreed.
- Interview: *"Your session cookie is sent automatically. What stops evil.com from making a transfer?"*

**S-40.14 A service accepts only tokens whose audience is our API (decided and built 2026-12-28, branch `m5/open-questions`).** Found as: a service accepts Keycloak's ID token as if it were an access token. Confirmed on the real Keycloak, 2026-12-24. Both are signed by the same realm with the same key, and we check neither the audience nor the token type (ADR-0009).
- Not a hole today: the only clients are ours, and the browser never sees an ID token. It was there before the gateway.
- Decision: Keycloak writes our API's audience into access tokens, and every service checks it. An ID token names the app that logged in instead, so it is refused.
- Why the audience: it also refuses access tokens made for another app on the same Keycloak. Rejected: checking `typ`, which stops only the ID token; checking both, since the audience already covers it.
- One audience for all services, not one each (Claude): the gateway passes the same token to every service. One each would need a token exchange per service.
- Cost: every new client that should call the API needs the audience set in Keycloak, or its tokens get a 401. It doesn't help against a stolen access token: that one has the right audience.
- In code (Claude): Boot's `audiences: flowpay-api` in `flowpay-platform.yml`, so every service gets it with no Java. In Keycloak, an audience mapper on each client that calls the API, not a default client scope: a client added later has to ask for access instead of getting it silently.
- Checked on a real Keycloak: both clients' access tokens carry `flowpay-api`, their ID tokens don't.
- Who: you (the audience); found by Claude.

**S-40.5 The gateway verifies the token before it counts by Customer.** Reading the id from an unverified token would let an attacker use a new fake id per request, or spend someone else's limit.

**S-40.6 Rate limits differ per endpoint, stricter on writes.** Over the limit is a 429.

| Traffic | Counted by | Per minute |
|---|---|---|
| `POST /v1/transfers` | Customer | 10 |
| `POST /v1/top-ups` | Customer | 5 |
| Other writes | Customer | 30 |
| Reads | Customer | 120 |
| No session | IP address | 20 |
| Stripe webhooks | IP address | 300 |

- Why: writes cost more than reads (you). Transfers also answer S-12.8: each attempt can reveal whether a Handle exists, and a frozen account's attempts each write a row.
- Webhooks by IP: a stranger's fakes use up only the stranger's limit. A real one refused with a 429 is sent again by Stripe, for up to three days in live mode.
- The numbers are starting values, not measured (Claude).
- Cost: people behind one shared address share the no-session limit.
- Who: you (per endpoint, writes stricter), Claude (what to count by, numbers).

**S-40.15 Each limit is a token bucket that refills evenly (step 4 talk, 2026-12-24).** A bucket holds a minute's worth: 10 transfers at once, then one every 6 seconds.
- Why (you): it absorbs a burst, but a caller can't keep bursting. It is also the usual default.
- Rejected: a fixed window that resets each minute. 10 transfers at 12:00:59 and 10 more at 12:01:00 are 20 in two seconds.
- Limit: over any 60 seconds a full bucket still allows about 20, the 10 saved up and the 10 refilled. The bucket smooths the rate; it doesn't halve that total.
- Interview: *"Token bucket or fixed window, and what does each allow at the edge of a minute?"*

**S-40.16 Shared addresses are accepted, because only logged-out traffic is counted by address (step 4 talk, 2026-12-24).** A logged-in Customer is counted by Customer, whatever network they are on.
- Behind NAT many people share one address. Counting address plus port (you raised it, and the flaw) doesn't help: the port changes with each connection, so reconnecting would give a fresh limit.
- A login is two gateway requests, so 20 a minute is about 10 logins per address. Raise the number if that proves tight.
- Who: you (the NAT analysis), Claude (why it is small here).

**S-40.17 A counter is forgotten only when it is full again (step 4 talk, 2026-12-24).** After a minute unused a bucket is full, and a full bucket is the same as a new one, so dropping it loses nothing.
- The real costs of memory over Redis: a restart resets every limit, and two gateways would count separately. Both accepted with one gateway (S-40.4).
- Who: you (the trade-off is accepted), Claude (when forgetting is free).

**S-40.18 Too many wrong passwords lock the account for a while: 1 minute after 5, growing to 15 (step 4 talk, 2026-12-24).** Keycloak's own brute-force protection, as realm settings. It was off, which is Keycloak's default.
- Tested 2026-12-24 on Keycloak 26.8.1: the 5th wrong password locks for a minute, and so does each one after it; every five more add a minute, so the 15 is reached at the 75th. The right password is refused with the same message meanwhile, a login that already exists goes on (refreshes included), and a successful login clears the count. Two failures within a second also lock.
- Why in Keycloak: the password is typed on its page, so the gateway never sees a guess.
- Why the account and not the address (you): an attacker changes address and carries on with the same account.
- Why temporary (Claude, you agreed): anyone who knows an email can lock its owner out on purpose. A permanent lock makes that one cheap attack; a temporary one wears off when they stop.
- Not covered: one common password tried on thousands of accounts. No account sees enough failures to lock. A limit by address on Keycloak's login page would slow it, and belongs in Caddy, which needs an add-on for it: decide in step 6.
- Interview: *"Someone is guessing a customer's password. What do you lock, and how is that lock abused?"*

**S-40.7 A timeout and a circuit breaker per service at the gateway; none added between services.** The timeout stops requests piling up behind a hung service; the breaker then answers 503 at once.
- One breaker per service, so a broken payment-service doesn't block wallet. Only timeouts, failed connections and server errors count, never a 4xx: "insufficient balance" is a correct answer.
- A 503 doesn't count (Claude, while writing this up): payment-service answers it quickly when only Temporal is down (S-39.17), and reads still work then.
- A timeout means "unknown", not "failed": the client retries with the same idempotency key.
- Why none between services (you): they talk through Kafka and Temporal, not direct calls. Checked in the code: the only direct calls go outside, to Stripe (Temporal retries them) and the Identity Registry (timeout and retry; its breaker stays open in S-9).
- Who: agreed.

**S-40.8 `/v1/ops` and `/v1/admin` go through the public gateway, which also checks the role. The service keeps its own check.** No session is a 401, a Customer a 403.
- Amends S-23.1, which foresaw keeping ops traffic off the public route.
- Rejected: private staff endpoints behind an SSH tunnel or VPN. Safer, but every staff member needs that access set up.
- Left over: a stolen ops login. Two-factor login in Keycloak would cover it; still deferred (S-23.3).
- Who: you (public, with limits and the role check), Claude (the second role check).

**S-40.9 Two kinds of caller have no session cookie.** Stripe's two webhook paths skip login and CSRF, because payment-service checks the signature. Bruno sends a JWT in the `Authorization` header, which the gateway verifies; no CSRF check there, because a browser never adds that header by itself.
- Who: Claude, you accepted.

**S-40.10 Caddy stands in front on one VPS: HTTPS, the built Angular files on `/`, and everything for the API on to the gateway.** Only Caddy's ports are open to the internet.
- Why (you): one container is web server, reverse proxy and TLS end. Claude: Caddy over Nginx, because it gets and renews certificates by itself. One address for frontend and API also means no CORS.
- Keycloak needs a public address too, since the browser is sent to its login page: a subdomain, also through Caddy.
- The gateway sees every request as coming from Caddy, so it reads the caller's address from `X-Forwarded-For`, trusted only when Caddy sent it.
- Who: you (the setup), Claude (Caddy, Keycloak's address, the forwarded address).

**Order changed:** the deploy-readiness review of S-37.9 to S-37.12 (production config, secrets, retention) moves from before the gateway to the deployment work, before anything goes live. It doesn't affect this design. Who: Claude, stated to you.

**S-40.19 Caddy comes last, just before deployment (2026-12-25).** The order is now: finish the gateway without it, build the Angular frontend, the deploy-readiness review, then Caddy and deployment. S-40.10 itself stands.
- Why (you): the reverse proxy belongs after everything it stands in front of is built. Claude: its settings depend on the frontend's files and on the server, so doing it now would be guessing.
- Moves with it: HTTPS, the caller's real address, a total time limit for slow bodies, which paths are public, Keycloak's address.
- Until then: Angular's development server forwards the API and login paths to the gateway, so the browser still sees one address.
- Cost: the gateway must not be put on the internet before Caddy. It has no HTTPS, and slow clients can hold its threads.
- You want to learn reverse proxies while designing it, so it starts with a discussion.
- Who: you.

---


## S-41. Angular frontend (design talk, started 2026-12-29)

Still open; nothing is built. Points collected earlier are in `build/angular-frontend-notes.md`.

**S-41.1 The frontend has screens for Customers and admins. Ops gets none.** A Customer can do everything the API lets them: KYC, Wallet, top-up, transfer, activity, notifications. An admin only reads: one dashboard on the summary endpoint.
- Why no ops screens: rare repairs on one known id, so Bruno is enough, and no endpoints listing stuck items are needed.
- Cost: the recovery work can't be seen by clicking around; it is shown through Bruno or the README.
- Who: you (scope); Claude (admin is one page, ops stays in Bruno).

**S-41.2 One Angular app; `/admin` is a lazy-loaded route in it.**
- Why: one developer, one read-only admin page. Two apps mean a second build, subdomain, login redirect and session cookie.
- Rejected: two apps on two subdomains, the usual choice (you raised it). Its real benefit is that a script injected into the Customer app can't use an admin's session; ours can only read totals. Split once admins can change things or another team owns it.
- The route guard is convenience only. The gateway and reporting-service check the role, so a tampered page gets a 403.
- Who: you asked whether two were worth it; Claude recommended one; you went on with it.

**S-41.3 On load the app asks the gateway's `/me` who is logged in: the Customer's id (added by S-41.12), a display name and roles, nothing else.** A 401 means logged out, and shows the public page. An admin goes to `/admin`, everyone else to the Customer home.
- Why (you): the browser holds only a session id, so the answer must come from the backend. Claude: the gateway, because it holds the session and needs no knowledge of a Wallet (ADR-0015).
- A logged-out `/me` has its own limit, 60 a minute per address, so visitors to the public page don't use up the 20 that login attempts share (built 2026-12-30).
- `roles` holds staff roles only; a Customer gets an empty list, because Keycloak has no "customer" role. `/me` also says when the 1-hour login ends.
- Who: you (`/me` on load); Claude (the gateway, its contents).

**S-41.4 The Customer home asks for the Wallet first, then for KYC only if there is no Wallet.**
- Why (you): most Customers have a Wallet, so most visits need one call.
- Only 409 `WALLET_NOT_PROVISIONED` means "no Wallet". A 503 or timeout is an error to retry, or an outage would tell Customers with money to do KYC. Verified without a Wallet yet shows "Setting up your wallet".
- Only the latest rejection is shown. Rejected: a history of attempts (mostly the same generic message, and needs a new endpoint).
- Deferred: warning before the last try; the API doesn't return the count.
- Who: you (the order, asked about history); Claude (the rest).

**S-41.5 One server-sent events (SSE) stream tells the browser that something changed, and the app then refetches it.** The notification bell and every waiting screen use it. An event carries a type and an id, never an amount or balance.
- Why (you): reuse one stream instead of polling, as a general channel and not only for notifications. Claude: only hints, because events can be missed and a screen built from them could be wrong.
- Rules: connect first, then fetch, and refetch on every reconnect. Waiting screens also check about every 30 seconds, with a cutoff: notification-service may be down, and some outcomes (a cancelled Top-up, a refund) send no event.
- Rejected: short polling everywhere (each poll counts as activity, so the 10-minute idle logout never happens); long polling.
- Cost: new backend work. notification-service hosts the stream, with open connections in memory (one copy only). It closes every few minutes, because the token is checked only when it opens. Those reconnects must not count as activity (S-41.10).
- To test before building: whether the gateway passes events on at once, and whether its 15s timeout cuts the stream.
- Who: you (SSE, the general channel, refetching); Claude (hints only, the rules, the fallback).

**S-41.6 A Top-up has its own page, `/top-ups/{id}`, and shows our state, never Stripe's.** After Stripe's "succeeded" it says "payment received, adding to your wallet" until the Funding is completed.
- A declined card or failed 3-D Secure check: try another card on the same Top-up.
- 3-D Secure is handled by Stripe's SDK (`confirmPayment`, `redirect: 'if_required'`); this page is the `return_url`. To test: that card checks stay in the dialog.
- Why the id is in the URL: a refresh reopens the form, since the API returns the `client_secret` while payment is possible. Otherwise a second Top-up is started while the first still holds part of the limits.
- When `FUNDING_COMPLETED` arrives, check the Funding, not the Top-up: payment-service may still say `PAID` for a moment.
- Who: you (another card, our state only); Claude (the page and URL, the Funding check).

**S-41.7 A Transfer whose answer never came is sent again with the same key, by the app.** It shows "Processing", tries a few times, then says "We couldn't confirm this yet" with a "Check again" button that also uses the same key. It never offers to start over there.
- Why: a Transfer is one database transaction, so it happened or it didn't; only the app doesn't know. Nothing finishes by itself, so the app must ask.
- Who: you (Processing); Claude (the resend, the button).

**S-41.8 A definite answer, yes or no, finishes an idempotency key. Only "we don't know" keeps it.** After a decline the next attempt gets a new key, even with the same details: the old key would replay the old decline.
- Who: you (new key after a decline, because the old one is already stored); Claude (the same-details case).

**S-41.9 The review screen shows the recipient's Handle, large and clear, and no name.**
- Why: Handles are generated (`adjective.noun.12345`), so a typo almost always belongs to nobody and is a 404 with nothing moved.
- Deferred: a masked name (your idea), which would catch a real Handle that belongs to the wrong person. wallet-service holds no names, the legal name is encrypted in kyc-service, and events carry no personal data on purpose; it would reopen that.
- Interview: *"How do you stop someone paying the wrong person?"* UPI apps must show the registered name; say why this one doesn't.
- Who: you.

**S-41.10 The app warns before an idle logout, then logs out, clears everything and shows the login. The gateway counts idle time itself and ignores the event stream.**
- How: at 9 minutes "Still there?", where "Stay logged in" sends one request; at 10 the app logs out. It checks the time again when the laptop wakes, and tabs share activity, so a forgotten tab doesn't log out the one in use. The 1-hour limit is warned about too, but can't be extended.
- Why the gateway must change: the stream reconnects every few minutes, and each reconnect is a request, so an open tab would never be logged out for being idle.
- Rejected: an event on the stream when the session ends (your first idea). notification-service hosts the stream and doesn't know about sessions, and a sleeping laptop misses events. It remains as a backup: after the session ends the stream's reconnect gets a 401, and the app clears itself.
- Cost: a small gateway change.
- Who: you (warn, clear, show login); Claude (the clocks, the gateway change, the flaw in S-41.5).

**S-41.11 After a new login, a Transfer whose answer never came is offered again, never sent by itself.** "We couldn't confirm ₹500 to calm.tiger.04821", with a "Check and finish" button that sends the same key.
- Why a button: the first request may never have arrived, so the payment may only happen now, perhaps hours later.
- The button goes away well before 24 hours, when wallet-service forgets the key and the same key would pay again. After that the app points to the activity list. The exact time is not decided.
- Who: you (log in again, then find out); Claude (the button, the expiry).

**S-41.12 The unfinished payment is the one thing kept when everything is cleared, together with the Customer's id. If `/me` returns someone else, it is deleted before anything is shown.**
- Why: keys are per Customer, so a second person on the same tab pressing the button would pay from their own Wallet.
- Interview: *"Two people share a computer. What can go wrong?"*
- Who: Claude, you agreed.

**S-41.13 An error message stays as long as its problem does.** Field errors sit next to the field. A refusal, such as a limit, stays on the form. Something that can't load says so in its own place, with "Try again" (and the trace id for a 500). A 500 while sending money is "we don't know", so it goes to "Processing" with the same key. Toasts are only for passing things: too many requests, a small action that failed, "You received ₹200".
- Rejected: toasts for everything but field errors (your first answer). A toast fades and leaves a blank page, or a decline nobody saw.
- If only notifications are down, only the bell says so.
- Who: you (field errors, toasts); Claude (the rule); you didn't object.

**S-41.14 The Wallet is one shared copy: a plain `WalletService` holding one `httpResource` for `/wallets/me`, balance and limits together. An event or our own write makes it reload; nothing ever sets the balance or subtracts from it.**
- Why: it is a copy of something the backend owns. Two changes can cross (you send ₹500 while ₹200 arrives), and only the backend knows the total.
- How: the SSE endpoint becomes an observable, and one place listens and calls `reload()`. Every view that reads the signal then updates.
- From Angular's docs: the old value stays during a reload, but reading the value after a failed one throws. So keep the last value and mark it "couldn't refresh".
- Rejected: NgRx SignalStore (your first idea): a separate library, worth it for lots of state the browser itself owns. A copy per page: they would disagree.
- Interview: *"Why no state library?"*
- Who: you (one shared copy, SSE to signal, plain service after comparing); Claude (`httpResource`, reload only, the failure case).

**S-41.15 Logging out does a full page load to the login screen.** It wipes everything in memory, so no service can be forgotten and show the next person a balance. Only S-41.12's unfinished payment stays, in `sessionStorage`.
- Who: Claude, stated to you.

**S-41.16 One folder per feature (`wallet`, `send`, `top-up`, `kyc`, `activity`, `notifications`, `admin`), plus `core` (event stream, session, idle clock, errors) and `shared` (small visual parts).** A page never imports from another page, only from `core`, `shared` and general features such as `wallet`. A lint rule fails the build otherwise, like ArchUnit in the backend.
- Why: a feature's files are found together, and the import rule can be seen and enforced. Angular's style guide and our backend do the same.
- Rejected: top-level `components/`, `services/`, `models/` (your first answer).
- Src: [Angular style guide](https://angular.dev/style-guide).
- Who: you (the import rule, by feature after the comparison); Claude (the pushback, the lint rule).

**S-41.17 A component only draws the screen. A feature's logic sits in a service of its own**, such as the send flow's key, retries and when to give up.
- Why: it is tested with a fake backend and a fake clock, without a screen.
- Who: you.

**S-41.18 The frontend has its own git repository. The two READMEs link to each other.**
- Cost: a change to both sides needs two pull requests, backend first, and nothing notices by itself when the two drift apart.
- Rejected: `frontend/` inside the backend's repository.
- Who: you; Claude named the cost.

**S-41.19 The API's TypeScript types are written by hand, in each feature's API file.**
- Why: about a dozen endpoints and one developer.
- Cost: TypeScript checks only our own code, so a renamed field in Java still compiles here and shows as a blank in the browser. The safety net proposed is one browser test against the real backend (testing, still open).
- Deferred: OpenAPI published by each service, with a generated client. It is the "write once, generate anywhere" idea for JSON over HTTP. A schema registry is usually for messages, and browsers can't speak plain gRPC.
- Interview: *"How do the frontend and backend stay in step?"*
- Who: you (too much to integrate here); Claude (the terms, the safety net).

**S-41.20 The frontend never does sums with money. Amounts stay text from the API to the screen.** The browser's formatter turns `"1200.00"` into ₹1,200.00. To compare, for a hint such as "more than your balance", both are turned into whole paise first; the backend still decides.
- Why: JavaScript numbers can't hold most decimals exactly (`0.1 + 0.2` is `0.30000000000000004`).
- Who: Claude, stated to you.

**S-41.21 Tailwind for styling, mobile first and responsive, light and dark. Clean and easy to use before pretty.** Dialogs, menus and keyboard behaviour come from Angular Aria and the CDK, which have no look of their own.
- Rules: one main button per screen; always say what happened to the money; plain words ("Verify your identity", not "KYC application"); never colour alone.
- Light or dark follows the device, with a switch in the menu.
- Rejected: Angular Material (recognisable look).
- Who: you (Tailwind, mobile first, both modes, usable first); Claude (Aria and CDK, the rules).

**S-41.22 The palette is navy and sand.** The page is sand with navy buttons; dark mode is navy with sand buttons. Colours are defined once and named by job, so changing them means one file.
- Light: page `#F6F1E7`, card `#FFFDF9`, text `#14223B`, quiet text `#5C6372`, button `#1B2F55`. Dark: page `#0D1626`, card `#162238`, text `#F1EADC`, quiet text `#A3ABBA`, button `#EBD9B4` with `#14223B` text.
- Green is only for money received, red only for a refusal or error.
- Rejected: indigo (Claude's pick; you: too close to Stripe), teal (near the green), ink, plum, ocean.
- Who: you, from Claude's six.

**S-41.23 The two screens we don't draw follow our colours too:** Stripe's card form through its appearance settings, and Keycloak's login page through a theme, a small task near the end. The login page is one of the first things a visitor sees.
- Who: Claude, stated to you.

**S-41.24 Rules and timing get logic tests, what a screen shows gets a screen test, and one full test runs the real app against the real backend.**
- Logic: the resend with the same key, and deleting another Customer's unfinished payment. Screen: a refusal stays on the form. Full: sign-up, KYC, Wallet, top-up, Transfer, which also catches a renamed field (S-41.19).
- Added to the second logic test: nothing about the payment is available until `/me` has answered.
- Who: you (which kind for each); Claude (one full test for both cases, the addition).

**S-41.25 Logic and screen tests run on every push. The full test is run by hand on the laptop, before each deploy.**
- Why: it needs five services, Keycloak, Kafka, Temporal and Postgres, and Actions minutes are limited.
- Cost: it can be forgotten, so it belongs on the deploy checklist.
- Tools: Vitest (Angular's default) and Playwright.
- Who: Claude, stated to you.

**S-41.26 No automated test types into Stripe's card form; it is checked by hand, 3-D Secure included. The full test pays through Stripe's API with a test card, as Bruno does.**
- Why: Stripe says its forms have security measures that prevent automated testing.
- Src: [Stripe automated testing](https://docs.stripe.com/automated-testing).
- Who: Claude, stated to you.

**S-41.27 The event stream's route gets a longer timeout of its own. The service closes each stream after about 5 minutes, and the gateway allows about 6.** Every other route keeps 15 seconds.
- Why: a test (2026-12-30) showed events arrive at once, but the gateway's timeout covers the whole response, so it cuts every stream at 15 seconds, busy or quiet.
- Why the service closes first: a stream cut by the gateway's timeout is logged as an error.
- The heartbeat is needed: the service notices that a browser left only when it next sends something.
- Rejected: polling only (simplest, but late news and constant requests). Living with the cuts (every reconnect refetches, so it is polling with extra parts). A longer timeout for every route (a hung service would hold requests for minutes).
- Cost: a second HTTP client in the gateway, for one route. Built together with the stream.
- Interview: *"Why does one route have a different timeout?"*
- Who: you, from Claude's three options after the test.

**S-41.28 There is one general stream, `/api/v1/events`, for any kind of live event. notification-service hosts it, in a `live` package beside `inbox`, and keeps its name.** The app opens one `EventSource` and passes each event on to whoever needs it.
- Why there: the service exists to tell Customers what happened, saved (`inbox`) and right now (`live`). It already handles 10 of our 15 event types, including every published one that changes a balance. The services that publish don't change: they announce to Kafka and don't know who listens.
- An event can go out live without a Notification, for example "KYC needs review".
- Rejected: hosting it in the gateway (your first idea). It would need Kafka and knowledge of every service's events, against ADR-0015, and could announce an event before the Notification is saved. What it would save: no forwarding, so no special timeout (S-41.27).
- Rejected: a separate live-events service (one more to run, and the same early-announcement problem). Renaming to "event service" (your idea): it says how the service works, not what it is for, so it rules nothing out. Merging reporting-service in: other readers, other questions, and one's trouble would delay the other.
- Limit: a stream can only pass on what a service publishes. A cancelled Top-up or a refund publishes nothing today (S-41.30).
- Interview: *"How did you add live updates?"* Without touching the services that produce the events.
- Who: you (one central, general stream, fan-out in the app); Claude (where it lives, the name).

**S-41.29 A live event is sent after its Notification is saved, in the same flow, not from a Kafka consumer group of its own.** Email or SMS, if ever added, each get their own group in this same service.
- Why: with its own group, the live event could arrive first; the bell would refetch and find nothing. Email depends on nothing here, and its own group means its failures and retries hold up nobody.
- Rule: two things that don't depend on each other get separate groups; if one needs the other finished first, chain them.
- If the service is down: no payment stops, Kafka holds the events and it catches up. Only live events are missed, and the app refetches on reconnect.
- Interview: *"What happens if your notification service goes down?"*
- Who: you (channels as separate groups in one service); Claude (the exception for live events).

**S-41.30 A Customer should be told when a Top-up is refunded. Built after the main screens.** They paid, the money couldn't be added to their Wallet, and it goes back to their card; today they learn that only by opening the Top-up.
- How: one new event from payment-service's outbox, one new Notification type, one migration.
- Why it was missing: nothing needed the event when refunds were built.
- A cancelled Top-up still gets no event: no money moved, and the Customer usually just left.
- Who: you found the gap and want the event; Claude (when, and why not for a cancel).

**S-41.31 The inbox announces a live event and doesn't know who listens (observer pattern, with Spring's own events). There is no shared `Channel` interface for SSE, email and the rest.**
- Why observer: everyone interested reacts. Adding email is one new listener; the inbox and SSE don't change.
- Rejected: observer plus strategy, with SSE and email as strategies in one loop (your idea). A strategy is for picking one of several ways to do a job. The channels also need different guarantees: a lost live event is harmless, a lost email is gone, so email gets its own Kafka group with retries (S-41.29). One loop would treat them the same, and today it would have one implementation.
- Where a strategy would fit: inside email, to choose how to send it (a provider, SMTP, a fake for tests).
- Interview: *"Why no channel interface?"* They share the event, not the guarantees of its delivery.
- Who: you asked; Claude (the distinction); you agreed.

**S-41.32 A live event carries only its type, no id.** Changes S-41.5, which said a type and an id.
- Why: the type is enough to know what to fetch again, and a Notification stores no Transfer's or Top-up's id.
- Who: Claude, stated to you.

**S-41.33 Each send to a tab runs on a virtual thread of its own.**
- Why: a slow browser blocks its sender, and must hold up neither Kafka nor the other tabs. Order doesn't matter, because events are only hints.
- Rejected: Spring's `@Async`, which needs switching on and a pool to size, and still sends to one Customer's tabs one after another.
- Limit: open streams are in memory, so one copy of the service only.
- Who: Claude, stated to you.

**S-41.34 The app's typeface is Anek Latin, stored in the app. The public page shows an example payment arriving; the other screens stay quiet.**
- Why: most screens show amounts. Anek Latin draws the ₹ sign and can line digits up, and it comes from an Indian type foundry, which suits a rupee wallet. The handle and the live arrival are what set FlowPay apart, so the first page shows them.
- How: CSS moves the slip and the balance, once. It waits until the wallet card is on screen, because on a phone that card is below the first screen. With motion turned off, people see the finished picture.
- Rejected: the device's default font (no character), Google's font server (tells Google about each visitor, and is another host for the security headers to allow), Hanken Grotesk (the packaged files have no ₹), Schibsted Grotesk (has both, but nothing to do with rupees).
- Cost: about 80 KB of font on the first visit, one more package.
- Who: you (asked for the design skill, chose font and live payment); Claude (which font, how it plays).

**S-41.35 The public page is a full landing page: a navy panel with the app on a phone, the handle in huge type, three steps, three promises. No "demo project" line.** Extends S-41.34.
- Why: the first version looked generic and empty. The strong wallet pages on Dribbble have a bold block of colour, the real product at once, and a specific claim. Ours is the handle: people pay you without your name or number.
- Every promise is one the backend keeps: the same key never sends twice, a Top-up that can't be added is refunded, idle logout after 10 minutes. No invented customers, ratings or numbers.
- Rejected: copying a template (someone else's work, and it would look like everyone's).
- To settle: with no demo line, the KYC form should say to use made-up details, since real people could type a real PAN. Decide in step 5.
- Who: you (fuller page, look at Dribbble, drop the line); Claude (the sections, the wording, the PAN point).

**S-41.36 The three parts of a Handle each have a colour, and the public page says what each part is. The page ends in a footer.** Changes S-41.35, where the handle ran edge to edge in one colour.
- Why: the size competed with the headline, and the parts explain themselves once they are coloured: a describing word, something from food, space, sport or money, five digits.
- Colours: teal, mango and blue, named `word`, `thing` and `digits`, all readable on the page in light and dark (contrast 4.7 or more).
- Corrected: examples use `calm.mango.04821@flowpay`. The generator has no animals, so `calm.tiger.04821`, used in earlier entries, can't exist.
- Footer: a plain row under a thin line, apart from the last panel (joined to it at first; you found that odd). Only links that lead somewhere (sections of the page, the backend repo). No invented privacy or careers pages.
- Who: you (the smaller size, the colours, explaining the parts, the footer); Claude (which colours, the correction).

**S-41.37 Keycloak keeps running the login pages, but we draw them: our own templates for the shared frame, login and sign-up, and our CSS for every other page. Built right after login works.** Changes S-41.23, which had a small theme near the end.
- Why: they are among the first things a visitor sees. A theme changes only the HTML, so lockouts, password reset, sessions and later two-step login all stay Keycloak's.
- Rejected: a login form in Angular (passwords would pass through our code, we would rebuild those features, and OAuth advice is against it). CSS alone (Claude's first pick, to keep upgrades cheap): this project pins its Keycloak version and won't be upgraded often, so the upkeep it saves is small.
- Cost: a Keycloak upgrade means comparing our three templates with the new ones.
- Limit: Keycloak is on another address and can't read the app's light or dark choice. It follows the device.
- Who: you (asked for a cohesive page, chose templates, the upkeep point); Claude (ruled out the Angular form, CSS for the rest).

**S-41.38 "Create your account" opens the sign-up form directly: `/oauth2/authorization/keycloak?sign-up` makes the gateway send Keycloak `prompt=create`.** Without it, `prompt=login` as before.
- Why: a new visitor would otherwise see a login form and have to find "Register".
- Rejected: linking to Keycloak's sign-up page from the app. The gateway starts every login, because it holds the state and PKCE secrets that finish it.
- Who: Claude, stated to you.

**S-41.39 Which page someone sees is decided by route checks, and `/me` is asked once, before the first page.** `/` is the public page or the Customer home, an admin is sent to `/admin`, and `/admin` doesn't exist for anyone else.
- It only decides what to show; the gateway refuses the data itself.
- If the gateway gives no answer within 5 seconds, the public page still shows, with a message. If logging out fails, the app says "You're still logged in" instead of pretending.
- The Back button can restore a frozen page from before a logout, so a page restored that way loads itself again.
- Who: Claude, stated to you.

---


**S-41.40 The Keycloak theme overrides one template, the frame; the login and sign-up pages stay Keycloak's.** Narrows .37, which planned three.
- Why: Keycloak's pages take nearly every class name from `theme.properties`, so our own names there plus our own stylesheet give full control of the look, and Keycloak's stylesheet isn't loaded at all.
- Rejected: copying `login.ftl` and `register.ftl`: code we wouldn't change, to compare again at each upgrade.
- Cost: the colours and the font are copied from the web app. The login pages follow the device's light or dark setting, not the site's switch, which lives in the other site's storage. Pages this realm doesn't use (one-time codes, passkeys) aren't styled. The frame leaves out Keycloak's language picker and organizations.
- Who: Claude proposed, you agreed.

**S-41.41 Sign-up rules are enforced by Keycloak: password 10 to 64 characters without the email in it and not a common one, names of letters in any language up to 50 characters.**
- Why: checked on the server, so the page can't be edited around them. Length instead of forced symbols, as NIST SP 800-63B says; forced symbols mostly give `Password1!`.
- Rejected: capital, digit and symbol rules. Confirming the email, which needs a mail server.
- Cost: 10 is below the 15 NIST asks when a password is the only protection; accepted for a demo, with accounts locked for a while after 5 wrong tries. The import applies the rules too, so the seeded passwords became `flowpay-customer`, `flowpay-ops` and `flowpay-admin`.
- The banned list, `common-passwords.txt`, is short and hand-written, only entries of 10 or more characters. It matches whole passwords, so `1234567890x` gets through; the lock after wrong tries covers that.
- Who: you asked for rules, Claude proposed these, you agreed. The banned list: you, after asking why no symbols are forced; without it `1234567890` was accepted.

**S-41.42 Google login comes after deployment.** Its button is already styled and stays hidden until the realm has Google.
- Why: the redirect address (`.../realms/flowpay/broker/google/endpoint`) changes with the real domain, and where secrets live on the server isn't decided.
- Open: whether Google may let someone straight in, when we ask for the password at every login; keep Keycloak's proof of ownership when the email already has an account.
- Who: you.

**S-41.43 Typing or clicking counts as activity: at 9 minutes the app sends a request by itself instead of asking "Still there?".** Adds to .10.
- Why: the gateway sees only requests, so someone filling in the long KYC form would be interrupted, or logged out, while working.
- One try per touch: if that request fails, the warning shows after all.
- Rejected: warning everyone at 9 minutes.
- Who: Claude proposed, you chose it.

**S-41.44 The warning box is the browser's own `<dialog>`, not the CDK's.** Changes .21 for dialogs; menus stay open.
- Why: `showModal()` already keeps the keyboard inside, handles Esc and blocks the page behind it. One library less.
- Who: Claude proposed, you agreed.

**S-41.45 Tabs share one time in `localStorage`: when a request last used the login. Removing it means logged out, and the other tabs leave too.** A 401 to someone who was logged in also leaves the page.
- Every way out loads the public page anew, so nothing stays in memory. If time is up and the gateway can't be reached, the page is left anyway.
- The hour's end is announced 5 minutes before, once, with "Got it" and "Log in again".
- Cost: the 10 minutes are written down twice, in the gateway's settings and in `login-clock.ts`. If they drift apart, the 401 still ends it, only without the right warning.
- Who: you (a 401 goes to the public page), Claude (the rest).

**S-41.46 One line above the KYC form asks people to make up their details. The landing page still doesn't mention a demo.**
- Why: once online, a visitor could type a real PAN, and we would store it.
- Rejected: a button that fills in made-up details (Claude's pick, so more visitors get past the form). Saying nothing.
- Who: Claude raised it, you chose the line.

**S-41.47 What the backend last answered is kept in one of four states: unknown, here, none, failed (`core/latest.ts`).** Used by the Wallet and the KYC application.
- Why: Angular's `httpResource` forgets its answer when a reload starts or fails, so the page would flicker or lose the balance. And "there is no Wallet" must never look like "we don't know".
- Rejected: the same logic written out in each service.
- Who: Claude, building .4 and .14.

**S-41.48 The KYC form uses Angular's signal forms. The browser checks only that fields are filled in and the PAN's shape; every other rule stays in kyc-service.**
- Why: one place for the rules (such as the age of 18). The backend's `errors[]` are short endings ("must be at least 18 years ago"), so the page puts the label in front, and its own messages are written the same way.
- An outage message is kept outside the form: a form error would block the retry until something is typed.
- A 409 or 429 loads the application again: something changed, perhaps in another tab.
- Rejected: reactive forms (older style, not signals); repeating the age rule in the browser.
- Who: Claude, building .14.

**S-41.49 What the app loads by itself carries an `X-Background` header, and the gateway doesn't count it as activity.** Adds to .10.
- Why: the stream closes every 5 minutes, and the app loads the Wallet again on each reconnect (.5). Those loads counted, so an open tab with nobody there would never be logged out.
- How: the Wallet and KYC reads always carry it. Someone who is really there is still seen: typing or clicking makes the app send a request that counts (.43).
- Safe to believe: a false header can only end the sender's own login sooner. The one-hour limit is unchanged.
- Rejected: loading again only after a click (the balance on screen would go stale); a list of paths in the gateway (it would have to know which pages load what).
- Interview: *"How does idle logout work when the page updates itself?"*
- Who: Claude, stated to you.

**S-41.50 Every event, and every (re)connection, makes the app load the Wallet and the KYC application again, whatever the event's type.** While waiting for KYC or the Wallet it also checks every 30 seconds.
- Why: one rule, and nothing to keep in step with the backend's list of types. The cost is a spare request now and then.
- The 30-second check needs no cutoff of its own any more: it doesn't count as activity, so the idle logout ends it (changes a detail of .5).
- After an error answer the browser gives up on a stream; the app opens a new one 30 seconds later.
- A failed reload keeps "no Wallet" as it was, so a half-filled KYC form isn't lost.
- Known gap: a change in the few milliseconds between the first load and the stream opening is seen only at the next event or reconnect (at most 5 minutes).
- Who: Claude, building .5 and .14.

**S-41.51 The review screen shows the Handle in its three colours, like the home page.** Settles the question left by .36.
- Why: the colours split it into word, thing and number, so a wrong part is easier to see. This is the last look before the money moves (.9).
- Who: Claude suggested it, you chose it.

**S-41.52 What each answer to a payment means is decided in one place, `send-service.ts`.**
- A definite no is a 404, 409 or 422 with one of our codes: back to the filled-in form with the reason, and a new key next time. A wrong Handle is shown at its field.
- A 429 keeps the payment and its key: the gateway stopped it before wallet-service saw it.
- Anything else, a 404 without our code included, is "we don't know". "Change" goes away, because a changed payment would be a second one; only the same key can be sent again.
- `@flowpay` may be left out when typing; the app adds it.
- The app writes its own words for each decline. The backend's say "Main Balance" and "Outflow Limit", which are our terms, not a Customer's.
- Who: Claude, from .8 and .13.

**S-41.53 Sending money looks like filling in a payment slip, the one from the public page.** The same slip is
written on, checked, and then lies a little askew once sent. Beside it: the balance, what is left of the sending
limit, and up to five Handles from the Customer's latest Activity; a tap fills one in.
- Why: you found the first version very generic, and alone on its page. The slip was already ours, and the people beside it
  save typing a Handle again.
- Rejected: labelled boxes on a card (the first version); decoration to fill the page, which helps nobody.
- Cost: the Handle field is a clear input over coloured text, because an input can't colour parts of its text. The list
  only looks at the latest 50 movements, and is left out without a message if it can't be loaded.
- Who: you rejected the first version; the slip is Claude's design, and you liked it. The KYC form, and maybe the balance
  section, get the same care after all the pages work (your call).

**S-41.54 An unanswered payment is sent again after 2, 4 and 8 seconds, and can be checked for 12 hours.** Settles the time left open in .11.
- After no answer, a broken connection or a 5xx only. Four sends stay well under the gateway's 10 a minute. A 429 along the way
  doesn't make it "not sent": an earlier one may have been paid.
- 12 hours, counted from the first send: wallet-service forgets a key after 24, and then the same key would pay again. After
  that the page says to ask the other person.
- It is remembered when it is sent, not when the review opens (as the plan had it): before that there is nothing to find out.
- Leaving the page stops the resends, and the home page then says which payment isn't confirmed.
- It lives in the `wallet` folder, because the home page and the send page both need it and pages don't import each other.
- Cost: it is kept per tab, so another tab doesn't know about it.
- Interview: *"The money moved, but the answer got lost. What does the user see?"* "Processing", then "Sent": the second
  try gets the first one's stored answer.
- Who: Claude (the times and the details), you approved the plan.

**S-41.55 A login that fails also ends the login that was already there.** The gateway ends it here and in Keycloak, and the public page
says why.
- The bug (you found it): log in as Severus, go back to Keycloak's page, log in as Roberto, and land in Severus's account. The second
  login fails, because its `state` was used up or Keycloak answers `already_logged_in`. The gateway then sent the
  browser to `/?login=failed` with Severus's session still alive, so the app showed his home page and never the message.
- No password check was bypassed: Keycloak did refuse a wrong one there. The danger is paying from the wrong Wallet.
- Rejected: staying in the first account with a warning (easy to miss).
- Cost: going back to Keycloak's page is sometimes enough to be logged out, because the gateway gets the same failure. A link from
  another site can also log someone out, and nothing more.
- Interview: *"Tell me about a bug you found by using your own app."*
- Who: you found it and chose this over the warning; Claude (the cause, the fix).

**S-41.56 A Top-up's page asks for the Top-up every 5 seconds while it can still change, and never for the Funding.** Changes .6, which
wanted the Funding checked when `FUNDING_COMPLETED` arrives.
- Why: running out of time and refunds send no live event, so the page must ask anyway. That also covers the moment when payment-service
  still says `PAID` although the money is in the Wallet: it is 5 seconds at most, and one source is simpler than two.
- The start's key isn't kept after a refresh, unlike a Transfer's (.12): nothing is charged before a card is entered, so a lost start
  only runs out of time. Until then it does hold part of the adding limit.
- `PAYMENT_TOP_UP_FAILED` is a 500 but a definite no: it isn't sent again, and the next try gets a new key.
- After starting, the form's address is replaced, so going back doesn't lead to a filled-in form that starts another.
- Who: Claude, you approved the plan; the common amounts beside the slip are Claude's addition.

**S-41.57 Visitors pay with test cards, helped by Stripe's own testing assistant and one line above the form.** Stripe shows the assistant
in test mode only; it fills in a test card. The line says it is a demo, not to use a real card, and which number works.
- Why: FlowPay stays in test mode once deployed, and a visitor knows no test cards. Our app can't fill in the fields itself: they are in
  Stripe's frame, which is also why no card number ever reaches us.
- Fallback, if the assistant looks wrong: turn it off (`developerTools`) and show test cards to copy.
- Link (Stripe's own sign-up, which asks for an email and a phone number) is turned off: visitors shouldn't hand Stripe their details for a
  demo, and the form becomes a third of its height.
- Src: [testing assistant](https://docs.stripe.com/sdks/stripejs-testing-assistant), [test cards](https://docs.stripe.com/testing).
- Who: you asked for ready test cards; Claude (Stripe's assistant, the line).

**S-41.58 The publishable key comes from the environment variable `STRIPE_PUBLISHABLE_KEY`, not from the code.** Locally from `.env` (ignored by
git; `.env.example` shows it); a variable in the shell wins. `ng.mjs` hands it to Angular's `define`, so the build fills it in.
- Why: another account or the deployed site needs no code change. It isn't about secrecy: this key is public by design, and the browser
  gets it either way. The secret key stays in the backend.
- Rejected: written in the code (Claude's first version); asking the backend for it at start (one build for every environment, but one more
  request and endpoint for a single value).
- Cost: another key needs a new build.
- Interview question: "Is it safe to have a Stripe key in the frontend?"
- Who: you.

**S-41.59 The card form asks Stripe whether the payment was already made before it shows itself.** Found by killing payment-service while a card
was being charged: Stripe's webhook was lost, our Top-up still said `AWAITING_PAYMENT`, and a refreshed page said "Your card wasn't charged"
although it was. Whoever believes that pays again.
- Why: until our backend hears of it, only Stripe knows. It also covers coming back from a bank's own page, so the page no longer
  reads `redirect_status` from the address, which anyone can forge.
- A form that doesn't load never claims that nothing was charged.
- The money itself was never at risk: when the payment window ended, the workflow asked Stripe, found it paid and funded the Wallet.
- Cost: one more request to Stripe each time the form opens; after a lost webhook the money takes up to the payment window (5 minutes).
- Interview question: "The card was charged and your server died. What does the customer see?"
- Who: you asked for the attacks; Claude (the fix).

**S-41.60 A page that is still loading after 4 seconds says so: "This is taking longer than usual. Nothing is lost."** Found by killing Postgres
right after a card was charged: the gateway waits up to 15 seconds for a service, and until then the page was an empty box.
- Rejected: a shorter gateway timeout, which would also cut off slow requests that would have worked.
- What the kills showed: Kafka carries only the news, so the Wallet was funded without it and the notification came 12 s after its
  return. The workflow's timers live in Postgres through Temporal: a deadline that passed while Postgres was dead was handled 4 s after
  its return. The gateway keeps logins in memory, so its restart logs everyone out, also in the middle of a payment.
- Interview question: "Which of your parts can die while a card is being charged, and what does each one cost the customer?"
- Who: you asked for these attacks; Claude (the message).

**S-41.61 Activity looks like a bank passbook, and home says when a Top-up is unfinished.** Dates in the margin, amounts on the right, and a
rubber stamp ("Declined", "Not finished", "On hold") only on rows that didn't simply go through. Home shows the latest 5; `/activity` shows all,
20 at a time. A line on the balance card names an unfinished Top-up and opens it.
- Why: after a lost webhook, home said nothing about money a card had already paid. The Activity API already had the `PENDING` row, so
  the backend didn't change. The look is yours: a plain list was too bland beside the payment slip.
- "Not finished yet", never "on its way": `PENDING` also covers a card form that was opened and never paid.
- Reading always starts at the newest row and loads every page shown, because what is new never appears on a later page. A new row is
  "printed" in; what was there before just stands there.
- An unfinished Top-up is checked every 30 seconds: running out of time sends no live event.
- Rejected: only the row (easy to miss); an endpoint of its own for unfinished Top-ups.
- Cost: with many pages open, each change loads them all again (hence 20 rows a page, not 10). The line only knows the newest 20 rows.
- Interview question: "Your list is paginated by cursor and also live. How do you keep it right?"
- Who: you (both the row and the line, and more character); Claude (the passbook, the rest).

**S-41.62 A passbook row unfolds a slip in place: the note, the exact time, the id to quote, and for a broken Limit its value.** Until then a
recipient couldn't read a Transfer's note anywhere in the app.
- Why: there are only two or three more things to say, and the reader keeps their place in the book. The list leaves the note out, so
  the slip loads the Transfer when it is first unfolded, and never again. A card payment's slip links to its Top-up's page.
- It opens like a printer feeding paper: in small steps, the torn end first, and back in with one pull. Not for reduced motion.
- Rejected: the browser's own `<details>` (Claude's first version). It needs no code, but only some browsers can animate it to a height
  they don't know yet. A button with `aria-expanded` and an `inert` slip does the same job everywhere.
- Rejected: a receipt page (thin for a page of its own). It may come back when the bell needs something to open.
- Cost: one request for each Transfer unfolded; a slip has no address, so it can't be linked to.
- Interview question: "Why isn't the note in the list response?"
- Who: you (rows should open, unfolding after seeing both drawn, and a movement with character); Claude (what the slip holds, the printer).

**S-41.63 Both forms have a Cancel that leads home. The card's page keeps "Back home".** Leaving that page doesn't cancel the Top-up: it stays
open until its time runs out, so "Cancel" there would be untrue.
- Who: you (Cancel on both forms); Claude (not on the card's page).

**S-41.64 Each month of the passbook is headed by a ring: what came in, what went out, and the net in the middle.** Green is in, navy
is out, and the amounts stand beside it, because a ring only shows proportions. A month with only refusals has an empty ring and ₹0.00.
- Why: a net alone hides how much moved. The ring is a small SVG drawn by hand, so no chart library comes in for one shape.
- The smaller part is never drawn below 3% of the ring, so it can be seen. The figures beside it are exact.
- Home keeps its five rows without totals, and "See all" is there from the first row on. It used to need more than five, so you couldn't
  reach the ring with a newer account (found by you). If a refresh fails, the page says so, and Try again loads the rows and the totals.
- Rejected: only the net, as GPay shows it.
- Who: you (months, all three figures, the ring with the net in the middle); Claude (amounts beside it, the smallest part, the failure).

**S-41.65 The backend adds up the months, from the Ledger, by India's clock: `GET /v1/wallets/me/months`.** It returns in, out and net for each
month in which money moved.
- Why the backend: the page holds 20 rows at a time, so its own sum would be wrong until everything was loaded.
- Why the Ledger: only money that moved is posted, so declines and unfinished Top-ups need no rule. The net of every month adds up to the
  balance, and a test checks that.
- Why India's clock: a month needs one start for everybody. The passbook's days use it too, so a row can't stand under the wrong month.
- Under `wallets/me`, not `activity`: Activity may not read the Ledger (S-38, an ArchUnit rule). Claude first put it there and the rule failed.
- Rejected: adding up the Activity rows in the backend (each feature owns its own rows and statuses, so the rules would be repeated).
- Cost: it adds up the Wallet's whole history on every load. A finished month never changes, so storing its totals is the next step. On
  a simplified trial table, 100,000 rows of one Wallet took about 35 ms; the real query also joins, so expect more.
- Known edge: a Top-up opened before midnight on the last day and paid after it is listed in the old month and counted in the new one.
- Interview question: "Why can't the page add up the totals itself?"
- Who: you (monthly totals); Claude (the endpoint, the Ledger, India's clock).

**S-41.66 The full passbook shows one month to a page, with "Show more" inside it. Home shows the latest five, from any day.** Tabs lead back
to the month the Wallet was opened in, and the month is in the address (`/activity?month=2026-11`), so a reload and Back keep it.
- Why: in one long list, February only appeared once all of March was loaded. Home and the full page also looked the same.
- The API: `GET /v1/wallets/me/activity?month=2026-11`. A month starts paging at its end and is cut at its beginning, in `ReadActivity`, so the
  sources' queries and indexes didn't change. Each reads at most one page of rows, however old the month.
- Measured on a trial table (300,000 rows, 100,000 of one Wallet): 0.03 ms for the first page of an old month, 0.08 ms for the next.
- The cut is made before the merge. After it, an older movement could promise a next page that turns out empty.
- When a month starts now lives in `shared/Months`: Activity may not use the Ledger's code, and both need the same answer.
- Rejected: home showing only today (empty on most days), home with three rows, one long list with month headings (Claude's first build).
- Cost: no scrolling through several months, and a movement from long ago takes one press per month.
- Interview question: "How do you page inside a month without making the cursor slower?"
- Who: you (the two pages looked alike, month pages, five on home, asked about speed); Claude (the address, how the API pages).

**S-41.67 The full page is the passbook itself: a navy cover with its title and owner in gold, a tab for each month, and pages that turn.**
Older months turn away over the spine, newer ones turn back. Not for reduced motion.
- Why: the month and its arrows stood above the book in the middle of the page, like any other site. Inside, they belong to the object.
- The turn is CSS, with Angular's `animate.enter` and `animate.leave`, so no animation library. The way it turns is decided as the page
  leaves: when it was a shared attribute, fast clicking restarted pages that were already turning.
- The cover also has the current balance (your idea). It's left out while it can't be refreshed: beside newer rows it would be wrong.
- Tabs show the newest month first, as the rows do. A long book scrolls its tabs and keeps the open one in the middle.
- Rejected: arrows above the book (Claude's first build).
- Cost: after a long month you scroll up to reach the tabs.
- Who: you (the whole page as a passbook you move through by month); Claude (cover, tabs, the turn).

**S-41.68 The bell prints notifications on a strip of receipt paper, and marks them read when it is opened and when it is closed.** It has a dot,
not a number: the API gives no unread count.
- Why not mark each one as it comes: the roll may lie open with nobody there, and a message nobody saw would count as read.
- Marking is one request per notification, ten to a page. One that fails stays unread and is tried again the next time.
- Notifications come whole from notification-service (`body`), so a new type needs no change here. Only handles get their colours.
- If notification-service is down, only the bell says so. It recovers by itself with the live stream, within about 30 seconds.
- A notification that comes while the roll is open prints in like a new passbook row. Both use one rule for what is new (`shared/just-printed.ts`).
  You asked for this after trying it.
- Rejected: a request that marks all as read (a backend change for at most ten small requests).
- Cost: a notification can't open its payment, because it doesn't carry the payment's id. The roll links to the passbook.
- Interview question: "When is a notification read?"
- Who: you (the printed roll, from two choices); Claude (when it is read, the dot).

**S-41.69 When money arrives, a small paper note says so on any page, for 7 seconds.** Only for a Transfer received or a completed Top-up.
- How: after each reload, what stands above the newest one we knew is new. So what was there at the start never counts, and nothing is said twice.
- Several at once: only the newest gets a note. The others are on the roll, with the dot.
- Who: agreed in .13; Claude (how it knows what is new).

**S-41.70 An unfinished payment that is too old to check links to the passbook instead of saying "ask them".** Ends .54's open point. Every
payment that went through is there.
- Who: Claude.

**S-41.71 A refunded Customer is told once, when Stripe says the refund succeeded.** Settles .30's open question. `TopUpRefunded` on a new topic,
`flowpay.payment.top-up`; Notification type `TOP_UP_REFUNDED`.
- Why not when it starts: a refund can still get stuck or fail, so the message would promise something that hasn't happened.
- What was there before: a Wallet that wasn't open already sent "We couldn't add ₹X", which never mentions the card. When funding broke on our side, nothing was sent.
- How it can't be lost or doubled: the event is written in the same transaction as REFUNDED, and only by the call that really moved the row.
- Rejected: when it starts (above); both (two or three messages about one payment within seconds).
- Cost: a stuck or failed refund is not announced; the Top-up's page says "Your money is safe with us" and ops get an alert. If the bank returns a
  refund weeks later, no message corrects this one. One paid back by hand sends nothing, since it didn't go to the card.
- Interview question: "How do you make sure a customer is told about a refund exactly once?"
- Who: you (when, from three choices); Claude (the event, its topic, no message for a manual refund).

**S-41.72 The admin page is a daybook: the bank's own book, with a line for each day and the wallets and disputes on the facing page.** 7 or 31 days,
kept in the address.
- Rejected: till rolls, where a longer strip means a busier day (exact amounts can't be read off, and 31 are too thin on a phone).
- Totals under the lines are added up in paise as whole numbers in the browser, because the endpoint has no total for the range.
- Bars all share one scale, so columns and days can be compared. One freak day makes the others tiny; the amounts still say it.
- The page turns between 7 and 31 days as the passbook's months do (you asked for it).
- Cost: only rupees. The endpoint can answer in several currencies; the page would show the first.
- Who: you (the daybook, from two drawings); Claude (the rest).

**S-41.73 The daybook keeps itself up to date: it reads the numbers again every 15 seconds, and only what changed is printed anew.**
- Why: a page that has to be refreshed by hand feels broken next to the passbook, which updates by itself.
- Why not live events, as for the Customer: those are sent to one person about their own wallet. Admins would need a new stream of everyone's activity,
  only to redraw totals. Asking again is far less to build and to run.
- It asks only while the page can be seen, and at once when it is seen again. The requests count as background, so an unattended admin is still logged out.
- Cost: every read is a line in the audit log (ADR-0010), so an open daybook writes 4 a minute. The log can't tell a person's look from the page's own.
- Rejected: a Refresh button (what Claude built first, to keep the audit log quiet; you found it wrong at the first try). Not auditing these reads: they
  are still a member of staff reading.
- When a later read fails, the numbers stay, with the time they are from (this replaces what .72 first said).
- Interview question: why is one page pushed to and the other polling?
- Who: you (that it must update by itself); Claude (how, and how often).

**S-41.74 No disputes on the daybook. The wallets go on its cover instead: all of them, and those opened this month.** They stand on a gold-ruled plate,
as the balance stands on the passbook's cover, and the book is a single page.
- Why: disputes aren't one of the project's main features, so half a page about them pulled the eye to the wrong thing. This replaces the facing page of .72.
- reporting-service still counts disputes and the endpoint still sends them; only the page leaves them out. Taking them out of the backend too would throw
  away working, tested code (the statuses that only move forward) to save nothing.
- Cost: the wallet table had no date. It now keeps the India day each wallet was opened (migration V4, ADR-0014 amended). A wallet counted before that has
  none, so it counts in the total but in no month. FlowPay isn't deployed, so only test setups have such rows.
- A day, not the exact time: it is all a count needs. Not a 15-minute slot as for payments: a count per month never has to move to another time zone.
- The page reads all 31 days once and shows the last 7 from them, so turning the page asks for nothing. One read serves the cover too.
- Rejected: counting the month from the wallet events when asked (topics keep 7 days); asking wallet-service (its data is private to it, ADR-0005).
- Interview question: a report needs a number nobody stored. What are your options?
- Who: you (disputes out, both wallet numbers on top); Claude (how).

**S-41.75 Sending and adding money are a cheque book: the slip on the right, and on the left the stub that stays in the book.** The stub has the limit on
top and the earlier slips below: the last payment with each person, a tap writes their handle. Once paid, the slip is torn off.
- Why: you found the limit too easy to miss, the list of handles awkward, and the page empty on a large screen.
- Rejected: a desk with loose notes and name cards around the slip (playful, but the card step stays empty).
- On a phone the limit comes first, then the slip, then the earlier slips.
- Built in two parts: the send page first, then adding money, with banknotes for the amounts and a "Paid in" stamp.
- Who: you (the cheque book with banknotes, from two drawings); Claude (the rest).

**S-41.76 The stub shows the most that can move right now, and which rule says so, not the limit over 24 hours.**
- Why: that limit is often not the one that stops you. A Customer with ₹8,453 saw "₹9,136 left" to add, while the wallet can hold ₹10,000: ₹1,547 fits.
- Sending: the least of the balance, the most for one payment, and what is left of 24 hours. Adding: the same, with the room in the wallet for the balance.
- It repeats rules that wallet-service checks, so the two can drift apart. It only helps: it never blocks the button, and the backend's no is still shown.
- Rejected: a new field from the backend with the answer. Better if a second client ever needs it; everything it is made of is already sent.
- Compared and subtracted in paise as whole numbers, like the daybook's totals.
- A recipient's limits aren't in it: the sender must not learn them.
- Interview question: when may a client repeat a server's rule?
- Who: Claude (found while drawing).

**S-41.77 A slip is signed when the payment goes through: the Customer's name is written on it in ink, and then it is torn off.**
- Only after the backend's yes, so a refused or unanswered payment is never signed. Before that the line says "Signed when you send it", because an
  empty line looks like one more field to fill in.
- The name is the one from sign-up, as text in a handwriting font (Herr Von Muellerhoff, OFL, bundled, 17 KB), uncovered from left to right. It stands
  there unseen from the start, so the font has come and nothing moves.
- It is decoration, not a signature in law. Screen readers get only the printed "Signed by".
- Cost: the font has English and Western European letters. Others (Hindi, Ł, Ş) are shown in the browser's own font, readable but less like ink.
- Rejected: letting people draw one (a step in the way of every payment); a picture of a signature (can't be made from a name).
- Who: you (a signature on the slip); Claude (what signs it, and how).

**S-41.78 The amount to add is laid down in banknotes: ₹100, ₹500 and ₹1,000, and each tap adds one more.** They go on top of what was typed, to the paisa.
- A note that would go over what still fits is greyed out. If the limits can't be loaded, every note works and the backend decides.
- Rejected: fixed amounts that replace each other (you found them generic, and they can't make ₹600).
- The colours are made up: they shouldn't look like real money.
- Who: you (banknotes that add up); Claude (the rest).

**S-41.79 "Paid in" is stamped, and the slip torn off, only when our state is FUNDED: the money is in the Wallet.**
- A charged card says "Payment received" and stays in the book. The stub's "After this" goes away then, since the balance may have the money in it at any moment
  and would count it twice.
- The slip keeps the card form's height while that loads, and shrinks once it is gone, so the book never jumps.
- Opening a finished Top-up again stamps it again: accepted, it has an address of its own and nobody is told it is new.
- Interview question: the card is charged, so why not say "done"?
- Who: you (a transition like the send slip's); Claude (what it waits for).

**S-41.80 A Wallet that can't be loaded is asked for again every 5 seconds, until it is there.**
- Why: found with wallet-service stopped in the middle of a payment. The money came in while the service was still starting, the one reload failed, and the page
  showed no balance until the next change.
- In the shared WalletService, so home, sending and adding all get it. In the background: it never keeps a login alive.
- Cost: 12 small requests a minute for each open tab during an outage, of the 120 reads a minute the gateway allows.
- Rejected: a "Try again" button on the stub (you don't like having to refresh).
- Who: Claude (found by breaking it).

**S-41.81 The navbar is the inside of an old bank: a navy beam with a gold edge, and signs that hang from it on chains.** The page you are at has the gold sign,
which hangs lower. It swings once when you get there.
- Why: until now every way led over home, and a row of underlined links had nothing of the rest of the app (your words: too generic).
- On a phone the signs are plates on a second beam at the bottom, near the thumb. The same links, only placed differently.
- No signs without a Wallet: then there is nowhere to go yet. A frozen or closed Wallet has no Send or Add money.
- The theme and Log out are behind the name plate. It is a browser popover: closing with Escape or a click outside, and the focus going back, come for free.
- Rejected: index tabs (the passbook and daybook have those already), a strip of tickets (tearing means "the money has moved").
- Who: you (the signs, from three drawings); Claude (the rest).

**S-41.82 The full passbook is as wide as the cheque book, with "Paid out" and "Paid in" as columns of their own.** With less room (a phone, the short passbook
on home) there is one column, with + and −.
- Why: with the signs you go straight from one book to the next, and the passbook was a quarter narrower. Only stretching it would put the name far from its amount.
  With two columns you can run down one and see only what you spent, as in a real passbook.
- It is a container query: the passbook looks at its own width, not the screen's, so the same component is right on both pages.
- The sign stays in the text for screen readers, who don't see columns.
- Who: you (it felt narrow); Claude (the columns).

**S-41.83 Home is an open leather wallet beside the passbook.** The handle is a card in the pocket that comes out a little when copied. The notes behind it depend on
the balance: none under ₹100, all three from ₹1,000.
- Why: a big number in a lone box was the most generic page left, and a big screen was mostly empty.
- Two small pockets on the front say what can be sent and added right now, each with a bar of its 24 hours. They replace "left of ₹10,000 in 24 hours", which
  promised more than one payment or the balance allows (as in .76).
- Both the number and the bar, because they differ: a nearly full wallet can take ₹626 with the bar almost empty. Why it is that number stays on the send and
  add-money pages.
- Rejected: one sentence with both amounts (built first; you: not very visible), a bar alone.
- The passbook shows the latest seven instead of five and ends level with the wallet, with "See all" as its last line (your wish). With fewer rows the rest was
  blank paper; now it has empty lines (.88).
- The wallet alone sets that height: an unfolded slip makes the rows scroll inside the book, not the page (your wish). The title, the date and "See all" stay
  in sight, and the book scrolls to a slip that unfolds below its edge. Not on a phone, where a scrolling box inside a scrolling page traps the thumb.
- Who: you (the wallet, from two drawings, and the bars); Claude (the rest).

**S-41.84 A row of the passbook leads to its top-up only if that isn't finished or was declined, as "See where it stands".** For a finished one the page repeats the slip.
- Cost: from a disputed one there is no link to its top-up any more.
- Who: you.

**S-41.85 Whatever the wallet's pages show is asked for again 5 seconds after a failure, until it is there (`core/keep-fresh.ts`).** Before, only the balance was (.80).
- Why: found by stopping wallet-service: afterwards the wallet came back by itself, with "We couldn't load your passbook" still beside it.
- One helper instead of the same lines in three places: load again after a live change, and after a failure.
- Who: Claude (found by breaking it).

**S-41.86 The KYC form is a bank's account-opening form on a clipboard: a box per letter, a signature, and the bank's stamp.** The stamp says where the
application stands: "Being checked", "Verified" or "Declined".
- Why: KYC is more than a form, it has an outcome you wait for. What was filled in stays on the sheet, no longer editable, and the stamp lands beside it.
- After a reload the sheet has only the signature and the stamp: the backend never gives the details back, and we don't keep them in the browser.
- "Verified" is green. The rule was green only for money received (.22); here it can't be mistaken for an amount.
- Rejected: a letter with a wax seal (no good place for errors or for the outcome), a card that fills in as you type (half of it is still a plain form).
- Who: you (from three drawings).

**S-41.87 The boxes are drawn behind one ordinary input; every letter is as wide as its box.** The date is typed as DDMMYYYY, no longer picked from a calendar.
- Why: ten inputs for ten letters break pasting, the caret, undo and screen readers. For a birth date, eight digits are quicker than a calendar.
- What doesn't belong, such as slashes and spaces, is left out while typing or pasting. An impossible date (31 February) is refused in the browser; the age stays the backend's rule.
- Interview: *"How would you build a one-time-code or PAN input with a box per letter?"*
- Who: Claude.

**S-41.88 Where the passbook on home has fewer entries than fit, the rest of the page shows empty ruled lines and the red margin line.**
- Why: the book is always as high as the wallet (.83), so one entry left a large blank block that looked like something hadn't loaded.
- They are only drawn (`blank-lines`), fainter than the lines between entries, and hidden from screen readers. They take only the space left over, so a full book, a phone and the full passbook page have none.
- Rejected: a book as high as its entries (uneven beside the wallet, and it grows with every payment); only a border under the last entry (the blank block stays).
- Who: you noticed it and suggested the border; Claude proposed the lines, you agreed.

**S-41.89 One Playwright test takes two people through the whole app, in Chrome, Firefox and Safari's engine, against the real services** (`e2e/full-journey.spec.ts`).
- Why: the unit tests answer for the backend themselves, so they stay green when the backend renames a field. This one doesn't.
- The second person's page is never touched while money arrives, so the live stream is tested too.
- It pays as Stripe's card form does, by confirming the payment with the publishable key and a test card. No secret key is needed, and the fields inside Stripe's frame aren't ours to test.
- Every run makes up new people and PANs, so it needs no clean database and all three browsers can run at once.
- Checked that it can fail: with `mainBalance` renamed in the answers, and with the live stream cut off.
- Cost: run by hand before a deploy, not in CI: it needs the whole stack and a Stripe key. Each run leaves test people behind.
- Interview: *"Your unit tests mock the API. What do they miss, and what do you do about it?"*
- Who: you (one test, all three browsers); Claude (how).

**S-41.90 The daybook lies open: money added on the left page, money sent on the right, each with its total on top.** As wide as the other books. This replaces the
single page of .72 and .74 and the totals under the lines.
- Quiet days in a row fold into one line ("1–29 Dec, 29 quiet days"), but never today, which isn't over. Before, 31 days were nearly three screens of "Nothing".
- It is still one table, with a second date column that is hidden from screen readers. So the lines of both pages always match, and a phone just leaves that column out.
- Cost: every date is there twice on a big screen. A folded line doesn't name the days one by one.
- Rejected: one wide page (the same table, only stretched).
- Who: you (too narrow; the open ledger, from two drawings); Claude (totals on top, the folding).

**S-41.91 The public page follows one cheque: Asha signs it at the top, and as you scroll it moves along a thread, past a promise at each stop, into the other person's passbook.**
Replaces the phone and the cards of .34 and .35. The headline, the handle taken apart (.36), the three steps and every promise stay.
- Why: the page still showed the first design, so people signed up from a picture of an app that no longer exists. And it shows what FlowPay does instead of describing it.
- How: every stop has a cheque of its own in the page. With room and motion these only keep the places, and one cheque moves between them. Its place comes from how far the
  page is scrolled, by the same function that draws the thread (`welcome/thread.ts`). On a phone, or with motion turned off, the cheques at the stops are simply what you see.
- Rejected: CSS scroll-driven animations (the thread and the cheque would each need their own copy of the path, and its stops move when the text wraps); an animation library (one more
  package for one page); the cheque moving between stops on a phone (it would cover the text).
- The login pages show the same cheque in place of the phone. Their form stays plain on purpose: a login should look familiar.
- Cost: the signature's font is now also a file in the Keycloak theme, and the theme's cheque is a copy to keep in step by hand.
- Interview: *"How do you tie an animation to scrolling without breaking the page for people who can't or don't want to see it?"*
- Who: you (the cheque, from three drawings); Claude (how).

**S-41.92 Keycloak's signing and encryption keys are named in the realm file, not made on first use.**
- Why: the browser test, run for the first time on an empty system, failed in two of three browsers at sign-up: "We couldn't continue this login". The file named only the ES256 key.
  Keycloak makes a missing HS512 or AES key when somebody first needs it, and people who arrive together each make it generate one. The login cookie signed with one key was then refused.
- Proof: eight people opening the login page of a new Keycloak at once got 8 HS512 and 8 AES keys, and 7 of their 8 logins failed. With both keys in the file: one of each, and none failed.
- Rejected: running the browser test's people one after another, or a retry (it would hide a fault that real first visitors get); opening the login page once after each start (easy to forget).
- Cost: only a new realm gets them. Keycloak doesn't import the file into a realm that exists already.
- After it: the 11 backend end-to-end tests pass from an empty system, and the browser test passes twice in a row in all three browsers.
- Interview: *"Your test failed once and passed on the second try. What did you do?"*
- Who: Claude.

**S-41.93 A friend tries to break FlowPay on his own Linux machine before Caddy with HTTPS and the VPS.**
- Why: a fault that needs a redesign is cheaper to fix before there is a live server. On his own machine he can stop services and change code, not only click.
- He builds everything from the source, in Docker, so he installs nothing else. Rejected: ready-made images (faster, but he couldn't try a fix of his own).
- He may read this log too. It still has to move out before the repo is ever public.
- Who: you (the friend first, a guided program, full access); Claude (built in Docker).

**S-41.94 The trial setup is one compose file on top of the end-to-end test's (`try/compose.yaml`), and the web app is served by Caddy from its own image.**
- The services are the ones the end-to-end tests run, included and not copied, so he runs what was tested. WireMock stays out when Stripe is real.
- The jars are compiled by a container (`docker compose run compile`), not inside an image build: generating the database code starts a Postgres, which needs Docker, and an image
  build has none. So the one Dockerfile stays as it is, and only changed code is compiled again (first time 2.5 minutes, then 6 seconds).
  Cost: that container may use the computer's Docker, which is as good as full control of it. Fine for our own code on a developer's machine, not for strangers'.
- Caddy now, on plain localhost: something has to serve the built app, and the pages and the API need one address for the login cookie. The same file gets the domain and HTTPS later.
  Rejected: Angular's development server (not made for it); the gateway serving the files (it holds routes and logins only, and every new page would restart it).
- Stripe's webhook forwarding runs as two containers, one per webhook address, so he doesn't install Stripe's CLI.
- For the VPS: the gateway counts requests without a login by the connection's own address, which behind Caddy is always Caddy's. All visitors would share one limit of 20 a minute.
- Keycloak keeps its accounts inside its container, so `docker compose down` without `-v` leaves Wallets whose owners can't log in. The program offers only "stop" and "delete everything".
- Tried from fresh copies of both repos: healthy 43 seconds after starting, the browser test passes in all three browsers, everything kept after a full stop and start.
- Interview: *"What does a reverse proxy do for you here, and what breaks when you put one in front?"*
- Who: Claude (how); you (a guided setup before the VPS).

**S-41.95 The friend's program is a terminal program in Go (`try/`): three setup steps, then a control panel to stop, kill, start and rebuild every part.**
- Go: one file he can run with nothing else installed. Rejected: Python (the right version and packages first), a shell script (no live screen).
- It only runs Docker Compose, so everything can be done by hand too. Every failed check names its fix; ports written down in one place only can move, the others can't.
- Live Stripe keys are refused before anything is sent. The settings file wins over keys left in the shell, which might be live ones.
- Starting a part uses `up --no-deps`: `start` also started Kafka when only wallet was asked for, which would have ruined the experiments.
- The compile container has a fixed name and is removed before and after: quitting used to leave one running, in the way of the next.
- Rebuilding a service also runs its database changes first. Found when V9 (contacts) came: the new service would have started on the old tables.
- Found with it, not fixed: a service started while Kafka is gone exits (Kafka's address can't be looked up). Restart policies at deployment cure it; they were on that list already.
- Interview: *"How did you make a system of 14 containers easy for somebody else to run?"*
- Who: you (a guided terminal program, the four screens from a drawing); Claude (how).

**S-41.96 The seed data is people from Hogwarts, and they go through the front door.**
- Eleven people sign up at Keycloak, hand in the form, pay with Stripe's test cards and send money through the API, all as a browser does. Nothing is inserted into a database.
  Rejected: SQL inserts (they skip the ledger, the events and the notices, so the pages would show a state the system can't reach).
- Every ending is there: verified, declined (Tom Riddle), never answered (Peter Pettigrew), no form (Myrtle), a broken card (Ron), a top-up over the limit (Draco).
- At the end every balance is compared with the story. Payments have fixed idempotency keys, so an interrupted run can be repeated. Tried with payment-service killed in the middle: nobody paid twice.
- A refund can't be shown honestly: a Wallet reserves the room before the card is charged, so a paid top-up isn't sent back in normal use.
- Cost: everything happened today, so the passbooks have one day.
- Who: you (Harry Potter, end to end); Claude (the story, how).

**S-41.97 A Customer can give any Handle a name of their own (a Contact), and the passbook shows the note.**
- Why: with real people in it, the passbook was a list of Handles, and nobody remembers those. The name is shown with the Handle under it, so what is paid stays checkable.
- Rejected: the legal name from KYC (the landing page promises that a Handle is all others see, and the name is encrypted in kyc-service on purpose, S-41.9); a name everybody picks for themselves (somebody calls themselves "FlowPay Support").
- Only its owner sees a name. It is in no event and no log.
- A Handle that doesn't exist can be named too, so there is no foreign key to `handle`: a refusal would tell which Handles are real.
- PUT and DELETE on `/v1/wallets/me/contacts/{handle}`: both can be repeated safely, so no idempotency key. At most 500 names, since the app loads them all at once.
- The app joins names to Handles itself: the server would otherwise put them into Activity, notifications and Transfers one by one.
- Activity now returns the note. It left it out before, to be read on the Transfer's own endpoint; that would cost one request per row.
- Notes and names share one text rule (`OneLine`).
- Cost: the first time a stranger pays, there is only a Handle and the note.
- *"Why can you save a contact that doesn't exist?"*
- Who: you (names in the passbook, name and Handle together); Claude (private names, the note, how).

**S-41.98 The name is written by hand, in ink, on the passbook's own line.**
- Why: a box with a button was a web form in a bank book (you). Print is what the bank wrote, handwriting what the Customer wrote, so nobody takes a name for something FlowPay checked.
- Rejected: an address-book card in the slip; a paper tag on a string (both drawn).
- The font is Kalam, not the cheque's signature: that one is a flourish, unreadable as a name, and has no Hindi letters.
- Every row, the bell, the pop-up, the send form, the review and the receipt show the name in ink with the Handle. On the review the Handle stays large: it is what gets paid.
- In a notification only the first Handle is turned into a person. A later one is in the note, where a sender can write any Handle and would otherwise appear under a name in the Customer's own ink.
- An empty line, or "Cross it out", removes a name. "Write it in" and "Cross it out" are in different places, so a double click can't write and remove.
- Names are loaded when the first Handle is shown, and tried again every 5 s. Until then there are only Handles. What was written on this page counts at once.
- The slip under a row loads nothing any more, except the limit of a payment that went over one: the note now comes with the list.
- Tried on the trial copy with the real services: wallet-service killed while a name was written (the text stays, the next try works), 45 writes at once (30 done, 15 refused by the gateway), no CSRF token (403), and another person logging in on the same browser (sees no names). The browser test covers naming, the live pop-up and crossing out in three browsers.
- Who: you (in character, chose this one); Claude (the three drawings).

**S-41.99 Everyone with a name is in an address book (`/people`), and can be searched from the cheque too.**
- Why: a name that can't be looked up again is only half useful. The search beside the cheque is for paying someone; the book is for seeing, changing and adding people.
- The search runs in the browser. All Contacts (at most 500) are loaded anyway, so the backend didn't change. It looks for every typed word in the name or the Handle, and ignores capitals and accents. Beside the cheque it also finds people who were paid and never named.
- Someone can be written in before any money has moved. The backend doesn't tell whether a Handle exists, so the page says a wrong one only shows when paying.
- Whoever is crossed out stays on the page, struck through, until it is left: their Handle may be nowhere else.
- "Pay" passes the Handle on in the router's state, not in the address, which ends up in browser histories and server logs.
- It has a sign of its own in the navbar, "People" ("Address book" is too long for a phone). First left out as five signs looked too tight; measured, they fit from 320 px. With a mouse the search is ready to type in; by touch it isn't, as the keyboard would cover the names. Enter goes to the cheque once one person is left.
- The Hogwarts people name everyone they pay or are paid by. The seed never replaces a name that is there.
- Rejected: a search in the backend (needless for 500 names).
- Cost: no list yet of everything paid to one person. That needs a new query in wallet-service.
- Who: you (wanted to see and search them, chose both places, and the sign); Claude (the drawings, the details).
- Interview question: when is it right to search in the browser instead of the database?

**S-41.100 The READMEs explain the system with four drawn diagrams, and the repositories go public instead of inviting the friend.**
- Diagrams: the whole system, one payment, one top-up with its refund path (main repository), and how an open page stays up to date (web app). Each shows what happens when something goes wrong, because that is what the project is about.
- They are SVG files with a background of their own, so they read the same in GitHub's light and dark mode.
- The request-by-request walkthroughs with Bruno moved to `docs/demos.md`: useful, but not what a first-time reader needs.
- Rejected: Mermaid (GitHub draws it, but its layout can't be controlled, and it looks like every other README). Inviting the friend as a collaborator (you: too much work).
- Cost: the diagrams don't change with the code. `build/readme-diagrams.py <folder>` draws them again after an edit.
- The `notes` branch is public with it, this log included (you: fine, move it later if needed). No keys are in either repository's history.
- There is no GitHub release with the program (you: why, when it is in the repository?). Docker compiles it with one command, since the friend needs Docker anyway. Cost: a longer command to copy.
- Open: neither repository has a licence. Commits show the author's email address.
- Who: you (public, a frontend repository, professional diagrams); Claude (the drawings, SVG).

**S-41.101 Findings from setting FlowPay up on a fresh Linux machine (Ubuntu 24.04, arm64).**
- One of the four addresses behind GitHub's downloads didn't answer, from the Mac either, so Gradle couldn't be fetched. The wrapper now tries 5 more times instead of none, and a failure shows its cause instead of the stack trace.
- The retries did not help on this machine: its DNS gave the dead address first every time, and all six attempts failed. They only help where the order changes. The run went on after the address was rerouted by hand on the test machine.
- A user without rights to Docker is told the exact command that fixes it.
- The rest worked: about 12 minutes from nothing to running (mostly downloads), 35 seconds for Hogwarts, 14 payments, no ledger discrepancies, no errors in any log, and wallet-service back 6 seconds after a kill.
- Not tested: a real Intel or AMD computer. The images exist for it, and the program starts under emulation.
- Who: Claude.

**S-41.102 The way home from the two books is a ribbon bookmark.**
- The passbook and the address book had a plain grey button under them, which belonged to no book. A ribbon sewn into the spine hangs out below instead, and comes out further under the pointer. The page keeps its height while it does.
- The same words and the same link, so the tests didn't change. The Back home buttons on the cheques stay: they match the paper they are on.
- Rejected: no button at all, since the Wallet sign above already goes home (at the end of a long month it is out of sight).
- Cost: one colour outside the theme, the same in light and dark.
- Who: you (saw that the button looked generic, before the demo video); Claude (the ribbon).

**S-41.103 For more days the daybook unrolls, and for fewer it rolls back up. It no longer turns a page.** The passbook and the address book still do.
- Why: the 31 days start with the same lines as the 7, so a page turned away only to show them again. The two pages also differ in length, so the whole book jumped by 967 pixels in one frame, at the start of one turn and after the end of the other.
- Now the lines that stay don't move, the older days come out below them, and the totals are printed anew as before. Rows that leave stay until the page has rolled up over them.
- Rejected: a turn during which the book grows along with it (built first, and smooth, but it still looked odd: nothing on paper turns that way).
- Cost: the heights are measured in code, because CSS can't animate to a natural height in Firefox and Safari. The unit tests don't cover the movement; it was measured frame by frame in Chrome, Firefox and WebKit.
- The passbook and the address book can still jump a little when two of their pages differ in length. Left alone.
- Who: you (saw the jump, and that the smoother turn was still odd); Claude (unrolling instead).

# Part I: Implementation

## I-1. Code structure

**I-1.1 Packages by feature, then by role: `api/`, `usecase/`, `domain/`, `persistence/`.** A controller calls one use case, and use cases only orchestrate.
- Rejected: full ports-and-adapters with an interface for every dependency. Interfaces exist only where a second implementation is real: the Identity Registry, the clock, events. Repositories are concrete classes.
- Cost: role sub-packages force `public` classes, so ArchUnit guards the boundaries instead of the compiler.
- Src: ADR-0005.

**I-1.2 The domain is plain Java: no Spring, no jOOQ.** It's tested without mocks, and ArchUnit fails the build otherwise.

**I-1.3 Domain objects are immutable, and transitions return a new object.** E.g. `verify(at)` and `reject(reason, at)` return the decided application and throw unless it's SUBMITTED. Saves are explicit: the domain never writes to the DB.
- Who: agreed (#10 Q4). You first proposed void commands that write to the DB; Claude pointed to ADR-0005 and ADR-0008.

**I-1.4 Read-only views skip the domain and query straight into response records.**
- Why: they protect no invariants (ADR-0005).

**I-1.5 Sealed result types instead of booleans or exceptions for outcomes.** E.g. `RegistryAnswer = Confirmed | Denied(reason)` and the use case's `Prepared = AlreadyDecided | Answered`.
- Why: a boolean loses *which* reason. A sealed type makes the compiler check every case in a `switch`.
- Who: agreed (#10 Q9; you started from "boolean + try/catch").

## I-2. Ids and time

**I-2.1 UUIDv7 ids, generated in Java by `platform/UuidV7`** (RFC 9562, a monotonic counter, `SecureRandom`), in all three services: kyc's and wallet's domains, and notification's repository (I-7.7). The column default `uuidv7()` is only a fallback.
- Why in the domain: the id is needed before the insert, for the evidence AAD, its FK and the outbox key.
- Why v7: it's time-ordered, so indexes stay local and ids sort by creation (used for cursors).
- Cost: two id sources. Ordering holds only within one process. Ids leak creation time.
- Who: agreed (#9 D8).

**I-2.2 Timestamps are truncated to microseconds in Java.** Postgres stores microseconds, so a value round-trips equal. The repository refuses finer values.
- Who: Claude.

**I-2.3 The decision time is when the registry answered, read from our injected `Clock`.** It isn't the registry's timestamp or the commit time.
- `ce_time` (when the outbox row was written) differs slightly; notification uses `ce_time`.
- Who: you (#10 Q7).

**I-2.4 API timestamps are `Instant`s, so they are always UTC (`2026-11-09T14:31:00Z`).** A client converts to the user's local time.
- Why: an API returns moments in time, not wall-clock times. The server doesn't know the user's time zone, and values with mixed offsets are easy to compare or sort wrongly. notification-service returned `OffsetDateTime`, which serialised with the JVM's offset (`+05:30` on the developer's machine, `Z` in CI), so its output depended on the server's settings.
- How: response records use `Instant`; `NotificationResponse` converts at the API edge. Every test JVM runs in `Asia/Kolkata` (`java-conventions`), so a leaked offset fails the tests in CI too, where the runner is UTC.
- Rejected: returning the user's local time (the server doesn't know it); pinning the service JVM to UTC (it would hide the bug, not fix it).
- Who: the user noticed `canResubmitAt` in UTC and asked; Claude explained the convention and found notification-service breaking it (2026-11-09).

## I-3. Persistence

**I-3.1 jOOQ + Flyway, not JPA.** The SQL is hand-written; the jOOQ classes are generated from the real schema.
- Why: you see exactly which statements a transaction runs and in what order, which matters for lock order. A schema change that breaks a query fails at compile time.
- Rejected: JPA/Hibernate (flush timing hides statement order, and annotations leak into the domain); Spring Data JDBC (unchecked `@Query` strings); `JdbcClient` (unchecked strings); `ddl-auto`.
- Cost: hand-written row ↔ domain mapping. The build needs Docker.
- Src: ADR-0008.

**I-3.2 Codegen runs Flyway on a throwaway Testcontainers Postgres during the build, cached on the migration files.**
- Why: the generated code has the real constraint names.
- Src: #5.

**I-3.3 Races are handled with `INSERT … ON CONFLICT (named column) DO NOTHING`, not by catching errors.**
- Why: in Postgres a raised violation aborts the whole transaction. ON CONFLICT leaves it usable, and 0 rows tells you that you lost.
- Always name the conflict target: a bare `ON CONFLICT DO NOTHING` also swallows Invariant breaches.
- ON CONFLICT works only for INSERT; see I-5.4 for UPDATE races.
- Src: #9 D5, #11, #12.

**I-3.4 A constraint registry per service maps names to ADR-0007 categories.** Constraint names are prefixed `pk_`, `uq_`, `ck_`, `fk_`, `ix_`, `trg_`, and primary keys are named too.
- Src: ADR-0007, #6.

**I-3.5 Money columns are `NUMERIC` with no declared scale.** With a declared scale, Postgres would silently round before the CHECK runs. `Money` uses `RoundingMode.UNNECESSARY`, compares with `compareTo`, and is never built from a `double`.
- Src: ADR-0004.

**I-3.6 Applied migrations are never edited, not even comments.** A stale comment is corrected in the docs or a new migration.
- Why: Flyway checksums every applied migration, so an edit fails validation on every existing database.
- Who: Claude (0.8).

## I-4. Events in code

**I-4.1 `Outbox.append` writes in the caller's transaction and refuses to run outside one.** It stores the W3C `traceparent`.
- `ce_type` has no version suffix; the version is in `ce_eventversion`.
- A `spec_version` column exists only because Kafka Connect's InsertHeader turns `"1.0"` into the number 1.
- Src: PR #25.

**I-4.2 `EventDispatcher` handles every record a `@KafkaListener` receives.**
- An unhandled type is skipped.
- Bad headers, an unknown version, or an invalid payload throw `NonRetryableEventException`, which goes to the DLT at once.
- Otherwise the inbox row and the handler's writes commit in one transaction.
- Retries: 5 attempts with backoff from 1s doubling to 10s, then `<topic>.DLT`. The DLT partition is picked from the key, so order holds there too.
- `auto-offset-reset: earliest`: a new consumer group never skips events.
- Re-drive with `infra/kafka/redrive-dlt.sh`.
- Src: PR #26.

**I-4.3 `PreparedEventHandler`: `prepare` (no transaction), then `handle` (in the inbox transaction).**
- This is how S-4.6 is built: a platform hook, because the dispatcher opens the transaction itself.
- Plain handlers are wrapped as "unprepared".
- `prepare` runs on duplicates too; `handle` runs once.
- Who: Claude (the mechanism), you (the principle).

**I-4.4 Database failures are sanitised before they leave the dispatcher.**
- A failure in `prepare` or `handle` that came from the database is replaced by an exception that carries only the category, SQLSTATE, constraint, table and exception types. No cause is chained.
- Expected violations and non-constraint DB errors stay **retryable** (`DatabaseEventException`). A Validation gap or Invariant breach is a bug that fails the same way every time, so it goes **straight to the DLT** (`NonRetryableEventException`).
- Why: Spring Kafka logs failures and copies the message and stack trace into DLT headers, and the driver's message holds row values (ADR-0007). Fixes 0.3.
- Rejected: a custom DLT header function plus custom logging. That would leave other log paths able to print the message; replacing the exception at the source covers all of them.
- Who: Claude (2026-11-09). Src: `EventFailures`, `EventFailuresTest`, `EventConsumerTest`.

**I-4.5 Retention purge.** Every 5h, in batches of 1000 by `ctid`, behind a Postgres advisory lock so one instance runs at a time. The first run is 1 minute after startup.
- Why not `SKIP LOCKED`: it needs an UPDATE grant the app doesn't have.
- Why run soon after start: a service restarted more often than every 5h would otherwise never purge.
- Src: PR #25, #26.

**I-4.6 Public event payloads are plain records in `libs/contracts`**, with `TYPE` and `VERSION` constants. The producing service wraps them in an `OutboxEvent`.
- Why: consumers compile against the same record, and contracts have no dependency on the platform.
- Src: 0.1 fix.

**I-4.7 `DeadLetterAlerts` logs one `ALERT` per dead letter, for every consuming service.** It wraps Spring Kafka's `DeadLetterPublishingRecoverer` in the platform's error handler (S-2.5).
- It carries the event's id, type and key, the consumer group, the kind of failure, and the original topic, partition and offset.
- After the publish, not before: if publishing to the DLT fails, the record is delivered again, so nothing was set aside yet.
- The failure's type only, not its message: a message may hold payload values (ADR-0007). The reason is in the `kafka_dlt-*` headers, which the re-drive's dry run lists.
- Cost: one alert per event. A database outage would have meant many; since S-2.7 it dead-letters nothing and alerts once.
- Who: you (alert on a dead letter), Claude (the mechanism), 2026-12-24. Src: `DeadLetterAlerts`, `EventConsumerTest`.

**I-4.8 `OutageBackOff` waits for the database, `DatabaseOutage` asks it and alerts (S-2.7).**
- Spring Kafka asks a `BackOff` for the next interval after each failure. During an outage ours answers "10 s" without using up an attempt; otherwise the usual back-off answers.
- The event itself is tried again each round, not only the probe. Harmless: kyc's `prepare` reads its database before it calls the registry, so an outage makes no registry calls.
- The consumer polls again after every wait, so Kafka doesn't take it for dead (`max.poll.interval.ms`, 5 min). With Hikari's default 30 s wait for a connection, a round is about 70 s.
- `Inbox` reports the first event that gets through, which ends the outage: a success never reaches the error handler, so without it the next outage wouldn't alert.
- Tested on real Postgres and Kafka: the kyc database refuses connections for 8 attempts, then both events are handled in order; an event that kills its own connection is dead-lettered after 5. Postgres itself isn't stopped, since the test JVM shares it.
- Who: Claude. Src: `OutageBackOffTest`, `EventConsumerOutageTest`; ADR-0002 amended.

## I-5. KYC in code

**I-5.1 Submit is one transaction:** validate → load history → check refusals → insert if none open (ON CONFLICT) → seal evidence → outbox → 201.
- `POST` returns 201 with no `Location` header.
- Who: Claude for the 201 detail. Src: PR #28.

**I-5.2 Validation.**
- PAN matches `^[A-Z]{5}[0-9]{4}[A-Z]$`.
- Legal name is NFC-normalised and trimmed, 1–100 characters, with no control characters.
- Age is checked on the date in India.
- A 422 points at the field and never echoes the value.
- Who: agreed (#9 D3).

**I-5.3 Verification steps.**
- `prepare`: find the application; if it's already decided, return `AlreadyDecided`. Otherwise decrypt the evidence, call the registry, and stamp the answer's time.
- `handle`: re-read the application and skip if it's decided. Otherwise decide, run the guarded UPDATE (0 rows means skip), and append the outbox event(s).
- A missing application or evidence, or evidence that can't be decrypted, is non-retryable.
- Src: `VerifyKycApplication`.

**I-5.4 `DUPLICATE_PAN`: check first, with the partial unique index as the backstop.**
- In the verify transaction, a self-join looks for another VERIFIED row with the same `pan_hmac`. If found, the application is Rejected `DUPLICATE_PAN`; otherwise it's updated to VERIFIED.
- If two race past the check, `uq_kyc_application_verified_pan` refuses the second. Its transaction rolls back and Kafka retries it; the retry's check sees the winner. **"The retry turns the rare race into the normal path."**
- Rejected: ON CONFLICT (INSERT only); a savepoint around the UPDATE (works, but adds nested-transaction complexity; you chose B: "our DB is protected either way").
- Cost: a race costs a rollback and about 1s.
- Who: you.

**I-5.5 Three guards stop a double decision, each with its own job.**
1. The domain throws if the application isn't SUBMITTED: fail fast, unit-testable.
2. `UPDATE … WHERE status = 'SUBMITTED'`: 0 rows means someone else decided first, so skip.
3. The trigger `trg_kyc_application_terminal`: the bug backstop.
- A stale event is skipped (inbox row committed, logged, no throw); throwing would retry and then dead-letter a harmless event.
- Who: agreed (#10 Q4, Q11).

**I-5.6 Retry numbers.**
- Per registry call: a 2s timeout and 3 attempts, with backoff 200ms ×2, only on `IdentityRegistryUnavailableException`.
- Then Kafka: 5 attempts.
- Worst case per event ≈ 5 × (3×2s + 0.6s) + 15s ≈ **48s**, well under `max.poll.interval.ms` (5 min). Past that limit, Kafka would think the consumer died.
- Library: Resilience4j 2.4.0 core modules (retry, timelimiter), configured in code with no Boot starter, so there's no auto-config magic. The timeout runs the call on a virtual thread and cancels it with an interrupt.
- Cost: no circuit breaker, so a dead registry gets 15 calls per event.
- Who: **Claude** (you delegated #10 Q10).

**I-5.7 Simulator rules, in order.**
1. Digits `9999`: always unavailable.
2. Digits `0000`: `PAN_INOPERATIVE`.
3. Last letter `Z`: `IDENTITY_MISMATCH`.
4. Anything else: Confirmed.
- Latency (50–300ms) and a failure rate (default 0) come from config.
- Why: tests and the demo stay deterministic.
- Cost: a user can pick their outcome. Fine for a simulator, but it must never see real data.
- Who: **Claude** (#10 Q12–13).

**I-5.8 Cryptography.**
- `pan_hmac` is HMAC-SHA256 over the **normalised PAN only**.
  - Only the PAN, because including the name would give the same PAN a different value and break uniqueness.
  - Keyed, because the PAN space is only about 10^11, so a plain hash is brute-forced in minutes.
- Evidence (`{pan, legalName, dateOfBirth}` as JSON) is sealed with **AES-256-GCM**: a random 12-byte nonce, stored as nonce‖ciphertext‖tag, with **AAD = application id**, so evidence moved to another row fails to open.
- Separate keys for the HMAC and the encryption, with a key id stored per row so keys can rotate. Plaintext buffers are zeroed. Decryption errors drop the cause, because it could quote the evidence.
- Cost: keys come from config or env, with no KMS. Rotating the HMAC key means recomputing every row. Anyone with the HMAC key plus the DB could brute-force PANs. **One-way door** once real data exists.
- Who: agreed (#9 D4).

**I-5.9 `GET /current` shows a hidden rejection with no code, only "We couldn't verify your identity."**
- Reasons: `PAN_INOPERATIVE` is visible; `IDENTITY_MISMATCH` and `DUPLICATE_PAN` are hidden.
- Who: agreed (#9 D7).

## I-6. Security and API in code

**I-6.1 ES256 only.**
- `sub` must be a canonical UUID.
- `/actuator/health` and `/error` are public; everything else needs a token.
- Sessions are stateless and CSRF is off (bearer tokens only).
- Realm roles map to `ROLE_*`.
- Src: ADR-0009, PR #17.

**I-6.2 Authz: `Decision = Allow | Deny(reason, CONCEAL|FORBID)`.** CONCEAL → 404, FORBID → 403.
- A missing policy is a compile error.
- No Action is needed where the query itself scopes by `sub` (kyc's current application, notification's mark-read).
- Src: PR #19.

**I-6.3 Problem codes are UPPER_SNAKE, e.g. `KYC_COOLDOWN`.**
- A validation error points at the field and never echoes the value.
- Every problem carries a `traceId`.
- Who: you chose UPPER_SNAKE over kebab-case (#9 D2). Src: ADR-0012.

**I-6.4 PII-safe code.** Masked `toString()` on PAN, name and DOB; no chained causes that could quote evidence; tests assert that no log line contains PII.

## I-7. Notification in code (PR #27)

**I-7.1 One listener on both topics,** group `notification-service.notify-customer`. Blocking retries, not `@RetryableTopic`.

**I-7.2 Dedup:** first the inbox, then `ON CONFLICT ON CONSTRAINT uq_notification_source_event_recipient DO NOTHING`.

**I-7.3 Cursor paging on the UUIDv7 id.** Default 20, max 100; it fetches limit+1 rows to know whether there's a next page.

**I-7.4 Mark-read is one idempotent UPDATE:** `coalesce(read_at, now())`, scoped by `sub`. 1 row → 204; 0 rows → 404.

**I-7.5 `occurred_at` = `ce_time`.** A missing `ce_time` goes to the DLT.

**I-7.6 Consumer payloads stay local tolerant readers; only the type names come from `libs/contracts`.** Why: the local records validate what Notification needs (`@NotNull customerId`, the Handle `@Pattern`, so a malformed Handle is a poison event) and ignore unknown fields. The contracts' plain records can't express that without putting Bean Validation into `libs/contracts`. Rejected: deserialising straight into `contracts.*` (validation is lost). Cost: two shapes per event; a renamed field shows up only in the consumer's tests. Who: Claude (refines 0.9's "consume `contracts.kyc`").

**I-7.7 Notification ids are set by the app (`UuidV7.generate()`),** as V1's comment says. The column default is only a fallback. Who: Claude (0.9).

## I-8. Wallet in code (#11, branch `m1/provision-wallet`)

**I-8.0 Claude wrote #11's human-owned core** (Wallet, Handle, ProvisionWallet), not you. Who: you (2026-11-09, "to finish M1 faster"). Cost: you get a walkthrough instead of having written it, so read I-8.3 to I-8.8 before an interview.

**I-8.1 Wallet: `ON CONFLICT (customer_id) DO NOTHING`.** 0 rows means the Wallet already exists.
- This also covers a concurrent delivery: the second insert waits on `uq_wallet_customer` until the first commits, then gets 0 rows. A test races two transactions to prove it.

**I-8.2 Handle: `ON CONFLICT (handle) DO NOTHING`, retried up to 5 times.**
- Format: `<adjective>.<noun>.<5 digits>@flowpay`.
- About 300 words in each list, kept in a resource file, so about 9 billion combinations.
- Shipped: 353 adjectives and 326 nouns in `handles/*.txt`. A test checks that each list has at least 300 words, each 1–10 letters `a-z`, with no duplicates and no word in both lists. `HandleGenerator` refuses a bad list at startup too. Who: Claude.

**I-8.3 The Wallet aggregate carries its current Handle.** It's an immutable record, `Wallet.provision(customerId, handle, now)`, plus `withHandle(other)` for a regenerated Handle. Why: in M1 a Wallet is only its id, owner and Handle. Rejected: a separate Handle aggregate, because nothing changes a Handle in M1. Who: Claude.

**I-8.4 Order: insert the Wallet first, then claim the Handle.** Why: `fk_handle_wallet` needs the Wallet row to exist, and inserting the Wallet first means a redelivery stops before any Handle is generated. Who: Claude.

**I-8.5 Five taken Handles in a row throw `HandlesExhaustedException`, which is retryable.** The whole transaction rolls back, Kafka retries, and the event ends in the DLT. Why: with about 9 billion combinations, five collisions mean the generator is broken (a fixed seed, say), and a re-drive after the fix should work. Rejected: `NonRetryableEventException`, because that would send the event straight to the DLT on a fluke. Who: Claude.

**I-8.6 Handles come from `SecureRandom`.** Why: a Handle is a payment address, so one Customer's Handle shouldn't help anyone predict the next. Cost: negligible. Who: Claude.

**I-8.7 `provisionedAt` is our clock at provisioning, not `KycVerified.verifiedAt`.** Why: it records when the Wallet came to exist. Who: Claude.

**I-8.8 `GET /v1/wallets/me` → 200 `{id, handle, provisionedAt}`, or 404 until the Wallet exists.** The Wallet is found by the token's `sub`, so no authz Action is needed (ADR-0010). The client polls it after KYC is Verified. Who: Claude.

**I-8.9 `WalletProvisioned` lives in `libs/contracts` (`contracts.wallet`).** Aggregate type `wallet`, so the topic is `flowpay.wallet.wallet`, keyed by the Wallet id. This matches what notification-service (PR #27) already listens to. Who: Claude, following 0.1.

## I-9. Build, tooling, tests

**I-9.1 Java 25 and Gradle 9, with convention plugins in `build-logic`.** Spring Boot's BOM is the single source of versions.

**I-9.2 `-Xlint:all -Werror` and Spotless (google-java-format, AOSP style).**
- google-java-format is pinned to 1.36.1, because 1.37.0 breaks Spotless.

**I-9.3 Docker image: Boot's layered jar on `eclipse-temurin:25-jre`, running as non-root uid 10001.**
- Rejected: Jib (no configuration-cache support; a Gradle 10 incompatibility).

**I-9.4 Local stack.**
- Postgres 18 with `wal_level=logical` and C.UTF-8 collation.
- Kafka 4 in KRaft mode.
- Debezium 3.7.
- Keycloak 26.
- grafana/otel-lgtm.
- Every secret is `${VAR:?}`, so a missing one fails fast.

**I-9.5 Debezium ownership.**
- A migration creates the publication; autocreate is disabled, so a missing publication fails loudly.
- Debezium creates the slot (runtime state, not schema).
- A heartbeat every 10s keeps a quiet slot advancing.
- Src: #7 comment.

**I-9.6 CI: GitHub Actions running `./gradlew build`.** Actions are SHA-pinned and kept current by Dependabot; permissions are read-only; the cache provider is `basic`; superseded PR runs are cancelled.

**I-9.7 Testing.**
- Tests come first (red → green), from each issue's acceptance criteria.
- Real Postgres and Kafka run in Testcontainers, set up like compose.
- Domain tests use no mocks. Use-case tests mock only the external port.
- Each test uses random customers and PANs, because rows persist.
- ArchUnit enforces the architecture.
- Test Postgres allows `max_connections=400` (300 until S-4.8), because each cached Spring context has its own pool.
- Cost: needs Docker; slower.

**I-9.9 The walking skeleton (#13) is a Bruno collection in `bruno/`, plus a demo in the README.** It inherits OAuth 2.0 PKCE (client `flowpay-bruno`) at collection level, so every request uses one token. Submit KYC generates a fresh ordinary PAN each run, because a Verified PAN can't be verified twice. The folder docs list the simulator rules (Q12). Who: Claude.

**I-9.8 Observability config.** Logs are a readable pattern locally and ECS JSON in Docker. Sampling is 100% locally only. The OTel logback appender is pinned to Boot's OTel version.

**I-9.10 One service's container tests run at a time; CI uploads test reports when a build fails.**
- Why: on PR #31's first run (2026-11-09) notification-service's test Postgres failed to start (`ContainerLaunchException`), and 18 of its 25 tests failed. No assertion failed; the same code passed on #29, #30 and locally. With `org.gradle.parallel=true`, each service's test JVM starts its own Postgres and Kafka at the same time as the others, on a runner with few cores. That is the likely cause, not yet proven: the log cut off the root cause and no reports were kept.
- How: a Gradle shared build service, `TestcontainersSlot`, with `maxParallelUsages = 1`, used by every service's `test` task (`spring-service` plugin). Compilation, codegen and the platform tests stay parallel. CI uploads `build/reports/tests` and `build/test-results` as an artifact when the build fails.
- Rejected:
  - Re-running failed jobs: a CI that needs re-runs teaches people to ignore red builds.
  - Test retry plugins or longer startup timeouts alone: they hide contention instead of removing it.
  - `org.gradle.parallel=false`: serialises compilation too, for no gain.
- Cost: CI and local builds take somewhat longer, because the three service test suites run one after another.
- If it recurs: the uploaded reports hold each test's full output, including the container logs.
- Who: Claude proposed it after the user asked why CI had a flaky failure; the user approved.

## I-10. M2 schema in code (#33, `V3__ledger_and_transfers.sql`)

**I-10.1 The database enforces the ledger's invariants, as ADR-0007's last line of defence.**
- Sum to zero in one currency: a deferred constraint trigger `trg_posting_balanced`, checked at commit, because a Journal Entry's Postings are inserted one by one. An empty Journal Entry sums to zero vacuously and fires no posting trigger, so `trg_journal_entry_has_postings` checks it from the other side.
- The triggers raise `check_violation` with `CONSTRAINT = '<trigger name>'`, so ADR-0007 classifies them by name like any constraint. The message carries no values.
- Non-zero Postings, one Posting per account per Journal Entry (it's the primary key), never-negative Customer accounts: CHECKs and keys.
- Immutability: grants. `wallet_app` has only SELECT and INSERT on `journal_entry`, `posting`, `transfer` and `funding`.
- Checked against a throwaway Postgres 18.6 before committing.
- Who: agreed (DB enforcement and grants); Claude (the mechanics).

**I-10.2 A Posting has its own `currency`, tied to its account's by a composite foreign key `(ledger_account_id, currency) → ledger_account (id, currency)`.**
- Why: ADR-0004 pairs every amount with a currency and checks scale per currency on the row; the composite key makes drift impossible. The trigger still checks that one Journal Entry uses one currency.
- Rejected: currency only on the account (the user's first instinct, "one place"): the scale CHECK would need a trigger with a join.
- Who: you (option c).

**I-10.3 CHECKs on a scale per currency use `CASE currency WHEN 'INR' THEN scale(x) <= 2 ELSE false END`.**
- Why: a `CASE` without `ELSE` yields null for an unknown currency, and a CHECK treats null as a pass.
- Who: Claude.

**I-10.4 Indexes.** `ix_transfer_sender (sender_wallet_id, created_at, id) INCLUDE (amount, status)`, non-partial, serves both the Outflow Limit SUM (filtering on the included status) and the sender's Activity, which includes Declined. `ix_transfer_recipient_completed … WHERE status = 'COMPLETED'` serves the Inflow Limit and the recipient's Activity. `ix_ledger_account_wallet` for the Balance Cap deliberately leaves out `balance`: an index on a column every Posting updates would rule out HOT updates on the hottest rows.
- Concurrency: the Limit SUMs are only safe because they run after the account locks.
- Rejected: a covering index on `limit_tier` (the user's first idea): one row, and its primary key already serves the lookup.
- Who: agreed (the user proposed the covering idea; Claude moved it to `transfer`).

**I-10.5 (amended by S-12.6: the status checks are placed, and all sender-side checks come before all recipient-side ones) The Transfer transaction's order:** idempotency key insert → resolve the Handle → refuse self → Transfer Maximum (no lock needed) → lock both Ledger Accounts in ascending id → insufficient Main Balance → Outflow → Inflow → Balance Cap → write the Transfer, Journal Entry, Postings and balances → outbox event. The response is written to the key row at the end of the same transaction.
- Who: agreed.

**I-10.6 Small schema choices.** `wallet.status` and `wallet.limit_tier` have no defaults, so a forgotten value fails rather than quietly becoming OPEN or REGULAR; this breaks M1 provisioning until #35. `ck_*_outcome` ties Completed ⇔ Journal Entry ⇔ no reason. `ledger_discrepancy` has three kinds (account balance, unbalanced Journal Entry, whole ledger not zero) and one open row per subject (`uq_ledger_discrepancy_open`, so the hourly job doesn't duplicate). `wallet_app` gets `UPDATE (balance)` only, which is also what `SELECT … FOR UPDATE` needs.
- Who: Claude (in the draft; the user approved it).

**I-10.7 Provisioning is fixed before any other wallet-service code in M2.** `ProvisionWallet` sets `status = OPEN`, `limit_tier = REGULAR` and creates the Main Balance Ledger Account in the same transaction (S-10.4), before any code that operates on Wallets.
- Why: V3 breaks M1's provisioning (I-10.6). Building on a broken base would mean every later slice's tests start from Wallets that can't exist.
- Who: you.

## I-11. Provisioning fix in code (`m2/schema`, 9493fb9)

**I-11.1 The domain mirrors the schema's types: `WalletStatus` is an enum, `LimitTierName` a value object, and `LimitTier` carries all four Limits.**
- Why an enum for status: its values are fixed by `ck_wallet_status` and every state changes behaviour (S-11.6). Why a value object for the tier: tiers are rows of `limit_tier` that migrations add (S-11.9), so a new tier must need no code change. `LimitTierName` holds the same regex as `ck_limit_tier_name`, and loading the whole row now saves #37 a second read model.
- Rejected: writing OPEN and REGULAR as constants in the repository (no domain meaning, and #36/#37 would have to add the fields anyway); a `LimitTier` enum (it would duplicate the table).
- Who: you ("compatible with the domain we built in the DB"); Claude (enum vs value object, the full row).

**I-11.2 Ledger code lives in its own `ledger` package (`domain`, `persistence`) inside wallet-service. `LedgerAccount`'s constructor holds the same rules as `ledger_account`'s CHECKs (owner, non-negative for Customer kinds, scale per currency), and `Currency` is an enum with its scale.**
- Why: code segmentation (you), and the domain rules are unit-tested without a database (ADR-0005). The CHECKs stay as the last line of defence (I-10.1).
- Cost: each rule is written twice (Java and SQL), so a new currency or kind changes both.
- Who: you (the package); Claude (mirroring the CHECKs, `Currency` in `ledger.domain`).

**I-11.3 A `LimitTierPolicy` picks the tier from the `KycVerified` payload; it returns REGULAR. `ProvisionWallet.provision` now takes the `KycVerified`, not just the customer id. The Main Balance's currency comes from the tier's `limit_tier.currency` row.**
- Why: when KYC starts producing tiers (S-11.9's cost), only the policy changes. Reading the currency from the tier keeps one source of truth for "which currency this Wallet holds".
- A tier the policy names that has no row throws `IllegalStateException` (a bug or a missing migration): the transaction rolls back and the event is retried, then dead-lettered.
- Cost: one extra `SELECT` on `limit_tier` per `KycVerified`, including redeliveries that find the Wallet already there.
- Who: you (the policy, the currency from the tier); Claude (taking the payload, the unknown-tier failure).

**I-11.4 Order in the provisioning transaction: tier → Wallet insert (`ON CONFLICT (customer_id)`) → Handle claim loop → Main Balance insert → outbox. The Main Balance insert has no `ON CONFLICT`.**
- Why: only a Wallet that was really inserted gets an account, so the Wallet insert is what guards against a second Main Balance. A second one would be an Invariant breach (`uq_ledger_account_main_balance`), never a normal outcome.
- Who: Claude.

**I-11.5 `GET /v1/wallets/me` returns `status` and `limitTier`. `WalletProvisioned` stays at v1 with no new fields.**
- Why the API: it's normal account information (you). Why not the event: it's always OPEN at provisioning, no consumer needs it, and a contract change costs a version.
- Who: you (the API); Claude (leaving the event alone).

**I-11.6 V3's constraints are registered in `WalletConstraints` with the categories `docs/schema.md` already gives them. `limit_tier`'s constraints have none in the doc (migrations only), so they're registered as Invariant breaches.**
- Why: `WalletConstraintsTest` failed on `m2/schema` because #33 didn't register them, and the registry is how ADR-0007 maps a violation to a response.
- Who: Claude.

## I-12. Idempotency keys in code (#34, branch `m2/idempotency`)

**I-12.1 The key is an opaque string: 1 to 255 printable ASCII characters, no spaces. Our frontend sends a UUID. A missing key is a 400 `IDEMPOTENCY_KEY_MISSING`, a malformed one a 400 `IDEMPOTENCY_KEY_INVALID`.**
- Why: the convention of Stripe (any string up to 255, UUID v4 recommended) and the IETF draft "The Idempotency-Key HTTP Header Field" (opaque, client-generated; 400 when a required key is missing). The server never rewrites the key, so the one in the logs is the one the client sent.
- Rejected: the user's first idea, a UUID with the hyphens removed: it buys nothing, the column is `text`, and a rewritten key is harder to trace. Strict UUID only: stricter than the industry for no gain.
- Who: you (opaque, UUID from the frontend, after asking for the conventions); Claude (no spaces, the 400 codes).
- Interview: *"Who generates the key?"* → the client, once per user action (one tap of Send); automatic retries reuse it, a new submit gets a new one.

**I-12.2 One annotation: `@Idempotent` on the controller method. A Spring AOP interceptor opens the transaction, writes the key row first, runs the method (the use case's `@Transactional` joins), stores the response, commits.**
- How: the advisor is a `ROLE_INFRASTRUCTURE` bean, like `@Transactional`'s, so Boot's auto-proxy creator applies it without AspectJ. Controllers become CGLIB proxies. Body validation (`@Valid`) runs before the method, so a 422 validation error never claims a key.
- Rejected: a servlet filter (it would hold the database transaction through JSON parsing, serialisation and error handling); explicit calls in each use case (not "one annotation", and HTTP responses would leak into the domain).
- Cost: the transaction spans the controller method, not just the use case. A startup check fails the service if an `@Idempotent` method isn't a POST, doesn't return `ResponseEntity` (a replay is built as one), can't be proxied, or `flowpay.idempotency.key-ttl` is unset.
- Who: you (an annotation, asked whether it can read headers); Claude (the interceptor, the startup check).

**I-12.3 Store a response only if the request committed a fact. Exceptions roll the key back with everything else, so a 404, a 500 or a lock timeout leaves nothing and the retry runs afresh. A committed Declined (422) is stored and replayed.**
- Why: the key de-duplicates one action by the user within a retry window; it doesn't cache business answers until they could change. A Declined Transfer is a row (it shows in Activity), so a retry must replay it, not create a second. A Handle-not-found writes nothing, so there is nothing to replay; and a recipient who registers later makes the retry succeed.
- Rejected: storing 500s (Stripe does, because its side effects reach card networks outside its database; ours are one local transaction, so a rollback really means nothing happened); expiry periods per outcome type (the user's question): it confuses the key's job with caching. A new attempt after a top-up is a new action with a new key.
- Also: a 5xx response returned without an exception, or a transaction already marked rollback-only, is rolled back and not stored.
- Who: you (don't store state-dependent errors; follow the industry); agreed (the rule "a committed fact").
- Interview: *"Why not store 500s like Stripe?"* → see Rejected.

**I-12.4 The request hash is SHA-256 over the method, the path and the body in canonical JSON: parsed into a generic `JsonNode`, keys sorted, no whitespace, numbers normalised (`100` = `100.0` = `1e2`). Each part is length-prefixed. A body that isn't JSON is hashed raw.**
- Why: compares by meaning, like Stripe compares parameters, without depending on a DTO class. A retry with reordered keys still replays.
- Rejected: raw bytes (false 422s whenever a client re-serialises the body); hashing the parsed DTO (fields it doesn't know are dropped silently, so two different bodies can hash the same: a false match is the dangerous error, it replays the wrong response).
- How: a `RequestBodyAdvice` reads the raw bytes for `@Idempotent` methods only, before MVC converts them.
- Who: you (the generic tree, "can't we build a generic object?"); Claude (number normalisation, length prefixes, the raw fallback).

**I-12.5 A replay returns the stored status, body, `Content-Type` and `Location`, plus `Idempotent-Replayed: true`. A stored problem gets the replay's own `traceId`. V3 gains `response_headers jsonb`.**
- Why: `Date`, trace and rate-limit headers describe each delivery, not the response. Byte-for-byte isn't possible anyway: `jsonb` doesn't keep key order or whitespace, which JSON clients ignore.
- Cost: V3 changed after #33 was committed. Safe because M2 isn't merged and V3 never ran outside dev; a local compose database that ran it needs a reset. `ck_idempotency_key_response` ties status and headers together; the column grant now includes `response_headers`.
- Who: Claude (you said "choose what is good production practice").

**I-12.6 An expired key is a new request. In the transaction: delete the row if `expires_at <= now`, then claim. The purge reuses `RetentionPurge` on `expires_at` with zero retention, every hour.**
- Why `expires_at`, not `created_at` − 24 h: it's the stored truth, so rows keep their own expiry if the TTL ever changes. The delete handles keys the purge hasn't reached yet.
- `RetentionPurge` needed no change: a key row is updated only inside the transaction that inserts it, so a committed row's `ctid` never moves.
- Who: you (expired = new); Claude (the delete-then-claim, the purge).

**I-12.7 `lock_timeout` is 2 s, set with `SET LOCAL` at the start of every idempotent transaction. A lock timeout (`55P03`) or a deadlock (`40P01`) is a 503 `TEMPORARILY_UNAVAILABLE` with `Retry-After: 1`; a deadlock is logged as an error (a broken lock order, ADR-0006).**
- Why 2 s: money transactions are milliseconds (ADR-0006), so 2 s only trips when something is really stuck, and a pooled connection is never held long.
- The timeout covers the rest of the transaction too, so #36's account locks get it for free.
- Who: Claude (the value, the problem code); ADR-0006 (the 503 and `Retry-After`).

**I-12.8 Fixes after a review by three Sonnet subagents (transactions, Spring MVC, spec and tests). None found a correctness or security bug in the design; these hardened it.**
- The query string is part of the hashed path, so `?a=1` and `?a=2` under one key are a 422.
- Stored bodies are read back with `BigDecimal` for decimals: `100.50` replays as `100.50`, never through a double. The request hash parses decimals the same way, so `0.1` and `0.10000000000000001` differ.
- The transaction is READ COMMITTED explicitly; the claim-then-read relies on it (under REPEATABLE READ the waiting duplicate would get a serialization error).
- A success returned from a transaction marked rollback-only (a swallowed inner failure) becomes a 500, not a 2xx for a side effect that was rolled back.
- The startup check also rejects bodies that aren't JSON (`String`, `byte[]`, `Resource`, streaming): a replay can't rebuild them.
- The advisor's order is fixed (`LOWEST_PRECEDENCE - 1000`): outside `@Transactional`, inside method security.
- Documented, not changed: the body is validated before the key is checked, so an invalid body without a key is a 422 `VALIDATION_FAILED`; every response returned normally is stored, so a 4xx `ResponseEntity` means a committed business outcome; `@JsonView` isn't supported.
- Who: Claude.

**I-12.9 Tests: an integration test in wallet-service drives test-only `@Idempotent` endpoints, whose side effect is an outbox row. Platform unit tests cover the hash and the startup check.**
- Covered: retry replays without running again, money exact; reordered JSON is a retry; the query string counts; an empty key header is missing; no token → 401 and nothing claimed; a returned 5xx and a swallowed rollback store nothing; another body or path → 422; another Customer's key doesn't collide; a committed decline replays as the same problem; a failure stores nothing; missing/malformed keys; invalid bodies claim no key; a bodyless endpoint; expiry and the purge (a movable test `Clock`); a concurrent duplicate waits then replays (it checks `pg_stat_activity` to prove the wait); a wait past the timeout → 503, then the retry replays; a duplicate runs afresh if the first rolls back; a concurrent duplicate with another body waits, then gets 422.
- Who: Claude.

## I-13. Ledger and dev Funding in code (#35, branch `m2/ledger`)

The user delegated most of #35's design ("let you choose"), keeping two calls: only the caller's own Wallet can be funded, and `Money` is not shared ("entities shouldn't be in a lib"). The user also asked for just enough to be modular: no stretched features, nothing that blocks later ones.

**I-13.1 The Ledger's API is two calls in the caller's transaction: `lock(accountIds)` returns the accounts read under `FOR UPDATE`, the caller checks its business rules against them, then `post(locked, journalEntry)` writes the entry and the balances.**
- Why: I-10.5 puts business checks (insufficient Main Balance, Outflow, Inflow, Balance Cap) between locking and writing, and they yield a Declined outcome, not an error. Those checks need data the ledger must not know (the `transfer` table for Outflow sums). With the split, the ledger keeps only its own invariants: the entry balances, every touched account was locked, and a Customer Ledger Account never goes negative. Breaking one of those is a bug, so it throws.
- Reconciles ADR-0006's "single entry point that … checks balance and limit invariants under those locks": posting is still the single entry point, the locks are the ledger's, and the limit checks run under them. Only their code lives with the feature that owns the rule.
- Rejected: one `post` call with a callback for the checks (the ledger calling back into feature code, which is harder to follow); `post` throwing `InsufficientFunds` for the caller to catch (S-11.12: exceptions are for rollbacks).
- Both calls are `Propagation.MANDATORY`: a row lock ends at commit, so a lock outside a transaction would be gone before the post.
- Who: Claude (the user delegated it).
- Interview: *"Where do limit checks live if the ledger is a domain service?"* → with the feature, under the ledger's locks.

**I-13.2 One statement locks every account: `SELECT … WHERE id IN (…) ORDER BY id FOR UPDATE`. Postgres locks rows as they leave the sort, so locks are taken in ascending id order. The order is the database's uuid order, never re-sorted in Java.**
- Why: Java's `UUID.compareTo` compares signed longs, so it disagrees with Postgres's byte order for about half of all pairs. Sorting in Java and locking one by one would let two transactions disagree on the order.
- A test locks the same two accounts in opposite orders at the same moment: both finish.
- Who: Claude.

**I-13.3 Balances are updated relatively (`balance = balance + amount … RETURNING balance`), and the returned value is compared with what the domain computed from the locked snapshot. A mismatch throws (the lock was not held, or a snapshot was reused).**
- Why: a cheap guard that turns a broken lock assumption into a rollback instead of a silent wrong balance.
- Who: Claude.

**I-13.4 The ledger sets `lock_timeout` to 2 s only when the caller has not set one (`set_config(…) WHERE current_setting('lock_timeout') = '0'`).**
- Why: ADR-0006 requires bounded lock waits in every money transaction, not only HTTP ones (I-12.7 sets it in the idempotency interceptor). M3's payment-service confirmation will arrive as an event, with no interceptor. Overriding a caller's tighter timeout would break I-12.7's configurability.
- Who: Claude.

**I-13.5 Funding Clearing is one hot row: every Funding, for every Customer, locks and updates it. Accepted for M2.**
- The user asked what this means ("I have no idea"). An `UPDATE` takes the row lock until commit, `FOR UPDATE` or not. So as long as one row stores the System balance, Fundings run one at a time on it. Each holds it for a few milliseconds (no remote calls, ADR-0006), so the ceiling is a few hundred Fundings a second.
- Options for M3, when real bank Funding may need more: (a) shard the clearing account into N rows (`kind`, `currency`, `shard`; the unique index changes; each Funding picks one at random; the reconciliation sums them); (b) don't store a balance for System accounts and derive it from Postings (it's never checked against a limit), so they need no lock. Option (a) keeps S-11.1's "every account stores its balance".
- Who: Claude (the user delegated it).
- Interview: *"What's your hot-row story?"* → it's measured in ms per transaction, so the ceiling is known; sharding is the next step and the schema allows it.

**I-13.6 `FundWallet` is the only way money comes in, whatever triggers it. M2's trigger is a dev-only endpoint, `POST /v1/dev/wallets/me/fundings`, whose bean exists only under the `dev` profile, so elsewhere the path is a plain 404. `bootRun` now runs `local,dev`; the Docker image stays `docker`.**
- Why `/v1/dev/…`: a gateway can refuse the whole prefix outside development, on top of the profile.
- The caller funds only their own Wallet (`me`, the token's `sub`), the user's call.
- 201 with the Funding, and no `Location`: a Funding has no resource of its own; Activity (#38) lists it.
- Body `{"amount": "500.00", "currency": "INR"}`. The amount must be a JSON string (ADR-0004): a JSON number is refused as unreadable (400) instead of being coerced by Jackson. A positive amount, at most 2 decimals and 12 integer digits, no leading zeros or exponent; `currency` must be `INR`. Otherwise 422 `VALIDATION_FAILED`.
- No Wallet: 404, thrown, so it rolls back and the idempotency key isn't stored (I-12.3).
- Who: Claude, except own-Wallet-only (you).

**I-13.7 The Declined path is built now, with the one reason M2 can produce today: `WALLET_NOT_OPEN`. The Funding row is committed, the answer is a 422 problem whose `code` is the reason and whose `fundingId` names the row, and `FundingDeclined` notifies the owner.**
- Why now (the user: "make sure our current features don't hinder future features"): S-11.6 already says a non-OPEN Wallet blocks Funding, so without it a FROZEN Wallet would be funded, which is a correctness bug, not a feature. #37 only adds a second reason (`BALANCE_CAP_EXCEEDED`) at the marked spot, with its `limit_value`.
- The Funding owner sees the precise reason: unlike a Transfer, a Funding has no counterparty to protect (S-11.7).
- The Wallet's status is read after the accounts are locked, so a future freeze that locks the Main Balance can't slip in between the check and the posting. In M2 nothing changes status, so this is for later.
- Who: Claude (the user delegated it).

**I-13.8 `FundingCompleted` = `{fundingId, walletId, customerId, amount, currency}` and `FundingDeclined` adds `reason`. They are published on `flowpay.wallet.wallet`, keyed by the Wallet, so a Wallet's events stay in order and notification-service needed no new subscription. No balance.**
- Why no balance: a balance is the Wallet's state at one instant. A consumer that shows it later, or out of order with a Transfer, would show a wrong number. The owner reads the current balance from `GET /v1/wallets/me`.
- notification-service validates the amount (plain decimal) and the currency (3 letters). An unknown reason gets the generic message, so a new reason never breaks it. Amounts are shown the Indian way (`₹1,50,000.00`).
- Who: Claude (the user delegated it).

**I-13.9 `GET /v1/wallets/me` gains `mainBalance: {"amount": "0.00", "currency": "INR"}`. `MoneyResponse` is the one shape for amounts in wallet's API. #37 will add Limits next to it.**
- The balance is read without a lock: it's for display, never for a check.
- Who: Claude (the user delegated it).

**I-13.10 (superseded by I-13.13: `Money` is now in `libs/money`) `Money` is a value object in `wallet.ledger.domain`, not in a shared lib. It fixes the amount to its currency's scale with `RoundingMode.UNNECESSARY`, so `equals` is safe (`100.5` = `100.50`), and combining two currencies throws.**
- The user's reason, refined: a lib would couple services by a domain type. Contexts share event contracts only, and those carry strings. (It's a value object, not an entity: it has no identity. The conclusion is the same.)
- `LedgerAccount.balance` is now a `Money`, so the currency lives in one place.
- notification-service has its own small `Amount` for display only.
- Who: you (not shared); Claude (the design).

**I-13.11 An ArchUnit rule keeps the ledger package free of `wallet`, `funding` and `transfer` dependencies (ADR-0005's "ledger does not depend on wallet/transfer", now enforced).**
- Who: Claude.

**I-13.12 Fixes after a review by three Sonnet subagents (ledger concurrency and transactions, API and Spring wiring, spec and tests). None found a correctness or security bug; these hardened it.**
- Only `Ledger` may construct `LockedLedgerAccounts` (an ArchUnit rule), so a business check can never run against balances that weren't read under the lock.
- The posted-balance check uses `compareTo`, matching ADR-0004's wording, though `Money`'s fixed scale already made `equals` safe.
- "Only OPEN moves money" moved from `FundWallet` to `WalletStatus.movesMoney()` (ADR-0005: rules on domain objects, use cases orchestrate). #36 reuses it for both sides of a Transfer.
- The concurrency test runs 8 Fundings at once, not 24. 24 exceeded the connection pool (10), and the queue on Funding Clearing could pass the 2 s lock timeout on a slow CI.
- New tests: a lock timeout on the dev endpoint is a 503 with `Retry-After: 1` and stores no key, and the retry with the same key then funds; a `null` amount is a 422; a replayed decline keeps `application/problem+json`, its `code` and its `fundingId`.
- Kept: a JSON-number amount is a 400 (unreadable), not a 422 with an `errors[]` pointer. Spring treats a wrong JSON type as unreadable before validation runs. Making it a 422 would need a custom `HttpMessageNotReadableException` mapping in the platform, which is out of #35's scope.
- Not fixed: the opposite-order deadlock test proves "no deadlock for these two", not "ordered by id". With UUIDv7 ids, insertion order and id order coincide, so a missing `ORDER BY` would likely still pass. The ordering rests on the query (`ORDER BY id FOR UPDATE`) and its javadoc.
- Who: Claude.

**I-13.13 Follow-ups after #35's hand-over (19a5788): `Money` moves to a shared lib, decline codes take the `WALLET_` prefix, ADR-0006 is reworded.**
- `Money` and `Currency` are in a new `libs/money` (`io.github.technoflask.flowpay.money`), plain Java with no dependencies. Your reason: it is a value type, not an entity, so sharing it shares no domain model. It holds arithmetic and scale, no business rule, like `BigDecimal`. ADR-0004 now names its home.
  - Rejected: putting it in `libs/platform`. That lib pulls in Spring, and the domain must stay plain Java (ADR-0005).
  - Kept: notification-service's own `Amount`. Amounts still travel as strings, and a reader that parsed them with the producer's `Currency` list would break if wallet-service started holding a new currency before notification-service was redeployed (tolerant reader). `Amount` accepts any ISO code; it only formats.
  - Cost: one more module; wallet-service depends on it. A change to `Money` now rebuilds every user of it, which is the point.
- Decline codes, as the context is the service (`KYC_` for kyc-service): `WALLET_BALANCE_CAP_EXCEEDED`, `WALLET_INSUFFICIENT_MAIN_BALANCE`, `WALLET_TRANSFER_MAXIMUM_EXCEEDED`, `WALLET_OUTFLOW_LIMIT_EXCEEDED`, `WALLET_INFLOW_LIMIT_EXCEEDED`, `WALLET_RECIPIENT_CANNOT_RECEIVE`; `WALLET_NOT_OPEN` keeps its name. `SENDER_WALLET_NOT_OPEN` and `RECIPIENT_WALLET_NOT_OPEN` became `WALLET_SENDER_NOT_OPEN` and `WALLET_RECIPIENT_NOT_OPEN`, not `WALLET_SENDER_WALLET_NOT_OPEN`.
  - One name everywhere (schema CHECKs, enum constants, `FundingDeclined.reason`, problem `code`), per ADR-0012's "a code reads the same in the API, the events and the code". Rejected: prefixing only at the API with a mapping, which gives each reason two names.
  - Rejected: `FUNDING_`/`TRANSFER_` prefixes. ADR-0012's context is the bounded context (the service), and Funding and Transfer live in the Wallet context (ADR-0001).
  - `V3__ledger_and_transfers.sql` is edited in place, not altered by a V4: M2 is unreleased and no shared environment ran V3. A local database that did fails Flyway's checksum and needs `docker compose down -v`.
  - Issues #36 and #37 still list the old names; their code will use the new ones.
- ADR-0006: lock then post, the business checks in the caller under the locks, the Ledger's own invariants, the rejected single-call design, the ArchUnit guard, and the Ledger's default `lock_timeout`.
- Who: you (share `Money`, prefix the codes, amend the ADR); Claude (the lib's shape, the exact names, editing V3).

## I-14. Transfer in code (#36, branch `m2/transfer`)

**I-14.1 Packages follow Funding: `transfer.{domain,usecase,persistence,api}`. `SendTransfer` (POST) and `GetTransfer` (GET) are the use cases; `TransferChecks.firstFailure` is the ordered chain (S-12.6, S-12.10) as a pure function over `UnderLocks` facts; `SenderDecline.of` is the one mapping to what the sender sees (S-12.4).**
- `TransferDeclineReason` knows its side (`SENDER`/`RECIPIENT`) and whether it is a Limit. `SenderDecline` drops the Limit value for recipient-side reasons too: the recipient's Limits are theirs.
- The use case throws for the three not-a-Transfer cases (`WalletNotProvisionedException`, `HandleNotFoundException`, `SelfTransferException`); the controller maps them to 409/404/422 with `WALLET_` codes.
- Who: Claude.

**I-14.2 The GET follows ADR-0010 in both layers: the query only finds the caller's own Transfers (sender or recipient), and the first `Action` in the platform library, `VIEW_TRANSFER`, hides a Declined Transfer from its recipient (`Decision.conceal` → the same 404 as a missing id). Refines S-12.5, which put the whole rule in the query.**
- Why: ADR-0010 already says every authorization rule is a policy in `libs/platform`, and queries are also scoped to the caller. Claude missed it during the design; the result for every caller is the one agreed.
- `TransferResource` carries both parties' customer ids and `completed`, a status flag that gates access (ADR-0010 allows those), never the amount or reason.
- Who: Claude.

**I-14.3 The amount and Handle are validated before the method runs, so a bad request never claims an idempotency key. `AmountInput` (pattern + `JsonStringOnly`) moved out of `DevFundingController`, so both money endpoints share it. The Handle input regex is `(?i)^\s*[a-z0-9.]{3,32}@flowpay\s*$`; `Handle.fromInput` strips and lowercases it (ASCII-only case folding, so no Kelvin-sign tricks). The note uses a custom `@ValidNote` constraint calling the domain's rule.**
- Who: Claude.

**I-14.4 Note rules in code: code points, not `String.length()`; trimmed; blank is none; refused: control characters (Cc), line/paragraph separators, lone surrogates, and text-direction overrides/isolates (U+202A–E, U+2066–9). Allowed: other format characters, so emoji joined by zero-width joiners work. `ck_transfer_note` spells out the Cc ranges instead of `[[:cntrl:]]`, whose meaning depends on the database locale.**
- Why the overrides: a note can be made to read differently from what was sent once a notification wraps it ("Trojan Source").
- Who: Claude (the review found the surrogate and locale gaps; the overrides were Claude's call).

**I-14.5 The decision time is read after the locks, in Transfer and (fixed) Funding. Before, a movement that waited on a lock could be dated earlier than one that committed ahead of it, which would have skewed #37's Limit Window and #38's keyset paging.**
- Who: Claude (found by the review).

**I-14.6 Tests.**
- Overdraft: 8 concurrent ₹10 Transfers from ₹50 → exactly 5 Completed, 3 Declined, ₹0, balance = sum of Postings. Fewer than S-12.11's 20-from-₹100: 8 stays under the connection pool (10), so nothing waits for a connection while others hold locks under the 2 s lock timeout. A warm-up Transfer runs first so a cold start doesn't push the queue past it.
- Deadlock: `SendTransferLockOrderTest` spies `Ledger` so every lock is held 300 ms; opposite Transfers then always overlap. Checked against a broken `SendTransfer` that locks sender first in a separate call: it fails with `deadlock detected`. (I-13.12 had noted the old test couldn't tell.)
- Idempotency: the same key in sequence and at once → one Transfer, one replay.
- Notification fixtures are serialised from the `libs/contracts` records, so a renamed field breaks the test as it would break production. The dedupe check follows the duplicate with an event on the same Kafka key (same partition), so it can't pass before the duplicate was handled.
- Who: Claude.

**I-14.7 Review by three Sonnet subagents (concurrency and transactions; API, authz and Spring wiring; spec and tests). No high-severity bug. Fixed: I-14.4's surrogate and locale gaps, I-14.5's timestamp, the weak deadlock test, hand-written notification fixtures, a vacuous dedupe check, a test Handle that could collide, a wrong javadoc. Logged as open: 0.17, 0.18. Noted for later features:**
- A freeze must lock the Wallet's Main Balance before changing its status; the checks rely on it (the comment in `SendTransfer`/`FundWallet`). Today nothing changes a status.
- The recipient's Handle is looked up before the locks, so a Handle retired in those milliseconds still receives. Decide when the Handle change is built.
- Pre-existing code still cites log ids (`S-11.x`, "see the decision log") in about 20 files on `main`'s M2 branches, against `CLAUDE.local.md`. Not touched in #36.
- Who: Claude.

**I-14.8 Controllers hold endpoints only (the user: "shouldn't we make dedicated controller advices? … I see that you don't write much modular code"). Per feature: `XRequest` / `XResponse` records (with their conversions: `money()`, `handle()`), `XDeclinedProblem` (the 422 and its detail texts), and `XExceptionHandler`, a `@RestControllerAdvice(assignableTypes = XController.class)` at `HIGHEST_PRECEDENCE`. Applied to Transfer and to #35's dev Funding.**
- Why scoped: an unscoped advice applies to every controller in the service; `HandleNotFoundException` means nothing to Funding. Why the order: the platform's advice catches `Exception` at the lowest precedence, so the feature's must come first.
- Claude had copied #35's single-file controller shape without questioning it.
- `GetTransfer.View.forSender` / `forRecipient` hold the "which side am I" rule once; the POST's 201 uses `forSender`, so it equals what the sender's GET returns.
- Who: you (advices, modularity); Claude (the split, scoping and order).

**I-14.9 Structure review of all M2 code (the user: "review everything. Write modularly … if you write good modular code from start … isn't it easy for you as an agent too to extend the code properly?"). Three Sonnet reviewers checked structure and readability, not bugs: platform/idempotency/authz; ledger/funding/wallet; transfer/notification. Fixed on `m2/transfer` in `26d7278` (code) and `f9b21ee` (tests). 617 tests still green.**
- **Rule:** the code holds one job per class, and a long method is split into named steps. Readable code is preferred over short code. The user wants this as a standing rule, also saved to Claude's memory.
- **SendTransfer and FundWallet** now read as named steps:
  - SendTransfer: `findParties` → `lockMainBalances` → `factsUnderLocks` → `complete`/`decline`.
  - FundWallet: `lockAccounts` → status → `complete`/`decline`.
  - #37's checks each slot in as one more step.
  - Event payload mapping moved to `TransferEvents` and `FundingEvents`.
- **Shared helpers replace copies:**
  - `platform.time.Timestamps` (`now(clock)` truncated to µs; `toColumn`) replaces 5 copied `column()` methods and 3 truncations. kyc-service's copy is left for the M1 review.
  - `Ledger.mainBalanceId` / `mainBalance` now throw instead of returning Optional; every caller already threw on empty.
  - `WalletRepository.statusOf` throws in the same way.
  - `LockedLedgerAccounts.requireCurrency` gives one currency check for both movements.
- **Decline types:**
  - `TransferChecks.Decline` became top-level `TransferDecline`, with a javadoc map of the three decline types (precise, shown, result).
  - `SendTransfer.Declined(transfer)` derives `decline()` from the Transfer, so the two can't disagree.
  - `Transfer` keeps `declineReason` and `limitValue` as two fields that mirror the columns. Merging them into one `TransferDecline` field was rejected for now: the churn across tests and the repository costs more than it saves.
- **Platform:**
  - The 300-line `IdempotencyInterceptor` was split: `IdempotentRequest` reads the request, `StoredResponseCodec` stores and replays, and `IdempotentEndpointCheck` validates at startup. The interceptor keeps only claim-or-replay.
  - `PlatformExceptionHandler` was split into `DatabaseFailureAnswers` (constraint, lock and database failures), `ValidationViolations`, `PlatformProblems`, and `ProblemDetailStamper` (a separate `ResponseBodyAdvice` bean for the traceId).
  - The READ COMMITTED `TransactionTemplate` stays a private factory, not a bean, because a bean would flip `@ConditionalOnBean(TransactionTemplate)` in the events auto-configuration.
- **Smaller fixes:**
  - `WalletResponse` moved out of `WalletController`.
  - `GetMyWallet.handle` was renamed `forCustomer`.
  - `ProvisionWallet` gained `claimAHandle` and `provisionedEvent`.
  - `Ledger.post` gained `writeBalance`.
  - `NotificationEventListener` now has one `on…` method per event.
  - `ConsumedPayloads.CarriesAmount` reads the amount once.
- **Log ids:** decision-log ids and the phrase "decision log" were removed from main's files (25 files, including ADR-0008, build-logic and notification's `NotificationResponse`). Comments now state the rule itself. This closes I-14.7's third note.
- **Tests:**
  - `TestHttp` (`Response`, `read`, `newKey`) and `TestBarriers` replace 3 and 5 copies.
  - `SendTransferConcurrencyTest` was split out of `SendTransferTest`.
  - `IdempotencyTestEndpoints` and `MutableClock` moved out of the 700-line `IdempotencyTest`.
- **Left for later:**
  - Splitting notification's `Events.java` and listener test.
  - `IdempotencyTest`'s copy-pasted slow-request scenario.
  - `RetentionPurge`'s positional `(table, column)` arguments.
  - `EventDispatcher`'s header parsing.
  - The JWT-subject-to-UUID helper, which exists in 3 places.
  - The last items are M1 code; they go with the M1 review.
- **Open: "no Wallet" has two exceptions and two answers.** Funding throws `WalletNotFoundException` → 404 `NOT_FOUND`; Transfer throws `WalletNotProvisionedException` → 409 `WALLET_NOT_PROVISIONED`; `GET /me` answers 404. Unifying the class is easy, but the status is a contract choice, so it goes to you (0.19).
- Who: you (the standard, the scope); Claude (the review and the changes).

## I-15. Limits in code (#37, branch `m2/limits`, b787a32)

**I-15.1 The Limit Tier classes move to their own `limit.{domain,persistence,usecase}` package: `LimitTier`, `LimitTierName`, `LimitTierRepository`, plus the new `WindowTotalsRepository`, `LimitUse`, `WalletLimits` and `ReadWalletLimits`. `LimitTierPolicy` stays in `wallet.usecase`: it decides provisioning, from `KycVerified`.**
- Why: `GET /me` (in `wallet`) needs the windowed totals, and Transfer and Funding need the tiers. With the tiers in `wallet` and the totals anywhere else, `wallet` and `limit` would depend on each other. Now `wallet`, `transfer` and `funding` all depend on `limit`, and `limit` depends only on `ledger`.
- Rejected: the totals in `TransferRepository` (then `wallet` → `transfer`, while `transfer` already depends on `wallet`).
- Amended by I-15.9: `WindowTotalsRepository` is gone; `limit.domain.WindowTotals` is a port that Transfer implements.
- Who: Claude.

**I-15.2 `LimitTier`'s amounts are `Money`, and it has `limitWindow` as a `Duration`. `LimitTier.wouldExceed(soFar, amount, limit)` is the one "over the Limit?" rule (strict `>`, `compareTo`), used by Transfer and Funding. `windowStart(now)` is `now − window`.**
- The repository refuses an `interval` with a month or year part instead of approximating it: a month has no fixed length. Write windows in days or hours.
- Who: Claude.

**I-15.3 `WindowTotalsRepository.outflow` / `.inflow` is the only query for "used": `SUM(amount)` of Completed Transfers, `created_at > now − window AND created_at <= now`, no currency filter (one currency per Wallet), so it stays on `ix_transfer_sender` / `ix_transfer_recipient_completed`. The checks and `GET /me` both call it (S-13.5).**
- Amended by I-15.8 (no upper bound) and I-15.9 (the query now lives in `transfer.persistence.TransferWindowTotals`, behind `WindowTotals`).
- Who: Claude.

**I-15.4 `TransferChecks` gains `beforeLocks` (the Transfer Maximum) and groups the facts under the locks into `SenderFacts` (status, Main Balance, Outflow used, tier) and `RecipientFacts` (status, Inflow used, held, tier). The chain is unchanged except for the three filled-in steps.**
- A decline by the Transfer Maximum is recorded without taking any lock, dated by the clock at that moment.
- `TransferDecline.atLimit(reason, value)` is the one way to build a Limit decline.
- Cost: the Outflow and Inflow SUMs always run, even when an earlier check fails: two index range scans per Transfer. A lazy chain would make the pure function harder to test.
- Who: Claude.

**I-15.5 Locking for the Balance Cap (S-13.4): `Ledger.customerAccountIds(walletId)` lists the gaining Wallet's accounts, which go into the one `Ledger.lock` call; `LockedLedgerAccounts.heldBy(walletId, currency)` sums the locked ones. `Ledger.held` is the unlocked SUM for display.**
- Transfer locks the sender's Main Balance plus all of the recipient's accounts; Funding locks Funding Clearing plus all of the Wallet's.
- Who: Claude.

**I-15.6 `GET /v1/wallets/me` gains `limits` (S-13.5) through `LimitsResponse`, its own DTO file. Its records are `WindowedLimit {limit, used, remaining}` and `HeldLimit {limit, held, remaining}`; `window` is `Duration.toString()` (`PT24H`).**
- Who: Claude.

**I-15.7 Tests: `TransferChecksTest` (every Limit at its edge and a paisa over, plus the order including the "exhausted Outflow vs frozen recipient" probe), `LimitTierTest`, `LimitUseTest`, `LockedLedgerAccountsTest`; against Postgres `SendTransferLimitsTest` (each Limit, the window edge with `MutableClock`, Declined Transfers not counted), `SendTransferLimitsConcurrencyTest` (8 at once, 5 complete, for Outflow and for Inflow), `FundWalletBalanceCapTest` (edge, and 8 concurrent Fundings), plus acceptance checks on `GET /me`'s limits and the Transfer Maximum's problem response.**
- `TestBarriers.runAtOnce` is now the shared helper (it was private in `SendTransferConcurrencyTest`); `TestMoney.inr` for amounts; `MutableClock.reset/advance` are public.
- The "second Customer Ledger Account" criterion is only covered in the domain (`LockedLedgerAccountsTest`): the schema can't hold a second one yet (0.20).
- Full build: 648 tests green.
- Who: Claude (the user delegated the tests, S-13.6).

**I-15.8 Review of #37 by three Sonnet reviewers (correctness and concurrency, code quality, design and decision compliance), the user's request; each finding checked against the code before acting. Fixes in 0db53c8 on `m2/limits`; 665 tests green.**
- No way was found for concurrent Transfers or Fundings to jointly exceed a Limit: every path locks before reading its sums and `now`, in one ordered call.
- **Whole-Wallet lock (from all three).** `Ledger.lockWithWholeWallet(walletId, others)` replaces the copied "list the Wallet's ids, add the other, lock" in Transfer and Funding. It re-reads the ids under the lock and refuses if one appeared (M3: a Pot created mid-lock would otherwise be missed). `LockedLedgerAccounts` records which Wallets were locked whole and `heldBy` refuses any other: before, a caller that locked only the Main Balance would get a low sum and the cap check would pass (fail-open). `mainBalanceOf` replaces a separate `mainBalanceId` query for the recipient.
- **Window upper bound dropped** (correctness reviewer): see the S-13.1 amendment.
- **Partial index:** the status is `DSL.inline('COMPLETED')`, because Postgres matches a partial index (`ix_transfer_recipient_completed`) only to a literal; a bound parameter may lose it under a generic plan. Not verified with EXPLAIN.
- **`limitValue` in problem responses** (found while checking): Limit declines carried the value only in the human `detail` text. Now a `limitValue` `MoneyResponse` field, for the sender's own Limits and for Funding; never for a recipient-side reason.
- **ArchUnit:** `limit` depends on no money feature, the ledger not on `limit`, and the feature slices are free of cycles (ADR-0005's promise for the new package).
- **Tests added:** an HTTP race of 8 requests through the idempotency transaction, checked to fail under REPEATABLE READ (1 of 8 succeeds) and pass under READ COMMITTED, so S-13.6's isolation guard is now real; Transfers and Fundings racing into one Wallet at the Balance Cap; `ReadWalletLimitsTest` (non-zero used/held/remaining, Funding not in Inflow, Declined on neither side, both directions leaving the window); the whole-Wallet lock and its guard; the interval conversion incl. month refusal; HTTP checks of the Funding cap and a hidden recipient cap. Shared `TestWallets.funded`, `TestTiers.small`, `TestMoney.inr`.
- **Smaller:** stale "(#37)" placeholders removed; `ReadWalletLimits` javadoc no longer overclaims; `ProvisionWallet` uses `LimitTierRepository.get`; the Transfer Maximum goes through `wouldExceed`; the tier is read once when both Wallets share it; per-field null messages in `LimitTier`; Funding's `decline`/`declineAtLimit`; why `HeldLimit` is its own shape; ledger prose no longer names the Balance Cap; CONTEXT.md gains **Limit Tier** and the Funding/Inflow rule; schema.md the whole-Wallet lock.
- **Accepted, documented in code:** a Transfer Maximum decline is dated before any lock, so it isn't ordered against the sender's locked Transfers. It never counts towards a Limit; only the sender's Activity (#38) could list it a moment out of commit order.
- **Not changed:** `wouldExceed` stays a static on `LimitTier` (moving it onto `LimitUse` is taste); `LimitTierPolicy` stays in `wallet` (it decides provisioning from KYC).
- **Cost noted:** both window sums scan a Wallet's Completed Transfers in the window while its locks are held. Fine for M2; a high-volume Wallet (a merchant) would need running totals or buckets later.
- **Open for the user:** 0.20, 0.21, 0.22 (all settled 2026-11-13; see I-15.9).
- Who: Claude (fixes); the reviewers (findings); you (the open rows).

**I-15.9 Limit reads its window totals through a port it owns: `limit.domain.WindowTotals` (`outflowSince` / `inflowSince(walletId, since, currency)`, plus default `outflow` / `inflow(walletId, tier, now)` that turn a tier into its window). `transfer.persistence.TransferWindowTotals` implements it; `WindowTotalsRepository` is deleted. Resolves 0.21 (b7950b3 on `m2/limits`, 665 tests green).**
- Why: your rule, "only as much access as it logically requires, and through methods". Limit needs one fact: how much a Wallet sent or received since an instant. Which statuses count (`COMPLETED`, now `TransferStatus.COMPLETED.name()`, so the compiler sees it), the columns and the partial index belong to Transfer. A new Transfer status is now weighed in Transfer's own package. `SendTransfer` also stops reaching into `limit.persistence` for its own data.
- Why Limit defines the interface (dependency inversion): `transfer` already depends on `limit` (`LimitTier`), and ArchUnit's `limitsKnowNoMoneyFeature` forbids the reverse. If Transfer published a method that Limit called, `limit` → `transfer` would make a cycle. With the port, every arrow still points into `limit`. In M3 Funding adds a second implementation for the Funding Limit without `limit` learning about it.
- Why plain parameters: turning a tier into a window start is Limit's notion, so it lives in the interface's default methods (inside `limit.domain`). Transfer only answers "sum of Completed Transfers after this instant".
- The contract moved onto the interface's javadoc: count only movements that moved money, strictly after `since` with **no upper bound** (S-13.1 amendment), zero when nothing counts, safe for a decision only under the Wallet's locks.
- Rejected: (a) accept the direct table read and record it (0.21's option a): it relies on a javadoc to catch a new status. A method published by Transfer and called by Limit: cycle, see above.
- Cost: one more type, and a reader follows an interface to find the SQL.
- Amends I-15.1 (no `WindowTotalsRepository` in `limit`) and I-15.3 (the query lives in `TransferWindowTotals`).
- Who: you (the principle and the port); agreed (Limit owns the interface, plain parameters: Claude recommended when you asked, you accepted); Claude (default methods, names).

## I-16. Activity in code (#38, branch `m2/activity`, c09eb9b)

**I-16.1 `activity` package: `domain` (`ActivitySource`, `ActivityItem`, `ActivityPosition`, `ActivityPage`), `usecase.ReadActivity`, `api` (`ActivityController`, `ActivityResponse`, `ValidCursor`, `ActivityExceptionHandler`). Sources: `transfer.persistence.SentTransfersActivity`, `ReceivedTransfersActivity`, `funding.persistence.FundingActivity`. 299 wallet tests green.**
- Merge: each source is asked for `limit + 1` items after the cursor; `ActivityPage.merge` sorts and keeps `limit`, and the extra one says whether a next page exists (the notification Inbox's trick, without a count). Exact, because the newest `limit + 1` overall are among each source's newest `limit + 1`.
- `ReadActivity` is `REPEATABLE READ`, read-only: all sources read one snapshot, so a movement committing between two queries can't appear in one and be missing from another. Read-only transactions never fail to serialize.
- UUID order: Java's `UUID.compareTo` compares signed halves, Postgres compares unsigned bytes; they disagree when a half's top bit is set. `ActivityPosition.UUID_ORDER` compares unsigned so the in-memory merge matches each source's `ORDER BY id` (found while writing the test, not by a failure; UUIDv7 IDs happened to be safe).
- The cursor accepts only the exact form it writes (canonical instant and UUID, whole microseconds); a bad one is the platform's 422 `VALIDATION_FAILED` naming `cursor`, via a Bean Validation constraint, like `limit`. No wallet: 409 `WALLET_NOT_PROVISIONED`.
- Decline reason for sent Transfers goes through `SenderDecline.of`, the same mapping as the Transfer endpoint and the event; Funding's reason is shown as recorded (the Customer's own).
- `TransferConditions` holds the inlined `COMPLETED` (moved from `TransferWindowTotals`) and the row comparison `(created_at, id) < (?, ?)`, so the `(wallet, created_at, id)` indexes serve each page.
- ArchUnit `activityKnowsNoMoneyFeature`: `activity` may use `wallet` (to find the caller's Wallet, as Transfer and Funding do, and `Handle`) but not `funding`, `transfer`, `ledger`, `limit` or the generated jOOQ classes.
- ADR-0005 amended (S-14.1). Repository javadocs no longer say "Activity reads it directly".
- Tests: HTTP acceptance (every kind newest first with fields; a recipient never sees a Declined Transfer; paging through movements of one instant with no gaps or repeats, under a frozen `MutableClock`; a movement arriving mid-scroll doesn't shift the next page; default 10; bad cursor/limit 422; no wallet 409), unit tests for the position, page merge and item invariants.
- Not done: Bruno requests (the collection has no Transfer requests either); EXPLAIN of the page queries.
- Who: Claude (implementation within S-14).


**I-16.2 Review of #38 by three Sonnet reviewers (correctness and concurrency, code quality, design and decision compliance), the user's request; every finding checked against the code before acting. Fixes in c5c6e03 on `m2/activity`; 314 wallet tests green.**
- No defect corrupts paging or leaks a decline: the merge, the order, the keyset predicate and the recipient-side filter were found sound by all three.
- **Bug: a forged cursor could give a 500** (correctness). `Instant.parse` accepts `+999999-…`, which `timestamptz` can't hold. Verified, then fixed: the cursor accepts only instants from the epoch to year 9999.
- **One token per position** (correctness, verified): `Base64.getUrlDecoder` accepts padding and non-zero trailing bits, so several tokens named one position. Now decode-then-encode must give back the input, which replaces the separate canonical-form checks.
- **Cursor encoding moved to the API** (`activity.api.ActivityCursor`; quality and design): the domain `ActivityPosition` is the pair and its order only. The controller calls `ActivityCursor.positionOf`, still validated first by `@ValidCursor`.
- **`ActivityItem` factories** `sent` / `received` / `funding` (quality): no 8-argument calls with positional nulls. The "counterparty iff TRANSFER" invariant is dropped from the shared type (design: it encoded Transfer knowledge; Pots in M3 would edit it); the factories require it where it applies. Correction to S-14.1's "Activity unchanged when Pots join": the use case and merge are unchanged, but `Kind` gains `POT`, as the app needs it to open the detail.
- **Statuses through the owners' enums** (`TransferStatus`, `FundingStatus` in a `switch`; quality): a new status fails to compile in the source, not at runtime. Funding's reason goes through `FundingDeclineReason.valueOf` as Transfer's does.
- **`SenderDecline.reasonFor`** (quality): the one mapping, used by `of` and by Activity; no more `of(precise, null)`.
- **`activity.persistence.ActivityPaging`** (quality): one keyset condition and order, taking each table's columns; `TransferConditions` is back to `COMPLETED` only.
- **Received source refuses a non-Completed row** outright (correctness: defence if the filter were lost).
- **REPEATABLE READ kept, reason corrected** (quality and design said it was unjustified). The real case: under READ COMMITTED the Funding query can run before a Funding commits, then that Funding and a Transfer it paid for commit, and the Transfer query returns the Transfer and older items; the page ends below the Funding and it is skipped for good. One snapshot prevents it.
- **`ActivityPage.fetchSize`** owns the `limit + 1`.
- **ArchUnit**: only `transfer` touches the generated `transfer` table/record and only `funding` the `funding` ones (checked to fail on a probe class); `ledger` and `limit` know no `activity`; the activity rule's comment now says what it allows from `wallet`.
- **Docs**: ADR-0008's Activity line (it still said one direct query) now matches ADR-0005 (design reviewer's CONFLICT; resolved by your S-14.1, so amended, not escalated). ADR-0005's view line says views guard no aggregate's invariants and restates the interface test. CONTEXT.md: **Counterparty** added; Activity lists Declined Fundings and the visibility rules.
- **Tests added**: a contract test over every `ActivitySource` bean (newest first, at most `limit`, strictly after the cursor, paging gives the whole list once, ties across page boundaries, no received Declined); a Declined Funding; the Transfer endpoint 404s the same Declined Transfer for its recipient; unsigned UUID ties in the merge; cursor spellings and ranges; `@CsvSource` for the validation cases.
- **Not changed**: sent and received stay two sources (each its own ordered stream on its own index); the third copy of the not-provisioned advice stays (locality); `IN`/`OUT` stays (documented why it isn't `SENT`/`RECEIVED`); page sizes 10/50 (your choice) vs the Inbox's 20/100; `limit=abc` is a 400 from Spring, platform-wide, not Activity's.
- **Open for you**: 0.23 (ADR-0010, one place for the recipient rule), 0.24 (scrolling can skip a late-committed, earlier-dated movement).
- Who: the reviewers (findings); Claude (verification and fixes); you (0.23, 0.24).

**I-16.3 Rows 0.23 and 0.24 settled (04b346f on `m2/activity`; 317 wallet tests green).**

- **0.23, the policy has the last word on lists** (you chose the variant). Your reasoning: like row-level security, which adds its own `WHERE` while the query still writes one, every Transfer goes through the policy, and our own filter is layered on top. Claude's addition: the layering is safe in one direction only. A filter *broader* than the policy is caught (the policy denies, the page fails). A filter *narrower* than the policy is not: the Customer just sees less, silently. That is fail-closed, the right way to be wrong for visibility, and the acceptance test that compares the endpoint and the list covers the other side.
- **Shape**: `transfer.persistence.SentTransfersQuery` / `ReceivedTransfersQuery` (renamed from `*Activity`) return `ListedTransfer(item, TransferResource)` (superseded by I-18.4: now plain facts, and `ShownTransfers` builds the resource), joined to both parties' Wallets through `TransferParties` and reading the status from the row, never from the filter. `transfer.usecase.SentTransfersActivity` / `ReceivedTransfersActivity` implement `ActivitySource` and pass the rows through `ShownTransfers`, which calls `Authorizer.decide(VIEW_TRANSFER, …)` per row. Sent rows too: the sender is always allowed today, but "always through the policy" means no list decides for itself.
- **A Deny throws `IllegalStateException` (500)** rather than dropping the row: dropping would return short pages and hide the bug; showing it would leak a decline. The received query's own `requireCompleted` check went: the policy replaces it.
- **Rejected**: the pure (b), policy only, no filter: short pages or refetch loops, and the partial index is lost. Plain (a), amend the ADR to let lists apply rules structurally: the rule would have two authorities.
- **Cost**: two primary-key joins to `wallet` per listed Transfer (at most 51 rows); one policy call per item (pure, in-memory). Tests need a caller in the security context (`TestCallers`); `ShownTransfersTest` covers allow, a recipient's decline, and a stranger's Transfer.
- **0.24, documented** (you chose (a), unsure). Claude's case for it: nothing is lost or wrong, only one scroll session can miss a movement dated a few milliseconds earlier than the page it should have landed on; balances and the Transfer endpoint are unaffected; the sender of a Maximum decline got the 422 in the response anyway; feeds commonly accept this. (b) costs a query under every money lock, including Pots in M3, for that window. If it is ever needed, it can be added later without changing the API.
- Who: you (both choices); Claude (the fail-closed direction, the shape, the case for (a)).

---

## I-17. M2 end to end in code (#39, branch `m2/e2e`)

**I-17.1 `SpanAttributes` in libs/platform (`platform.tracing`, its own auto-configuration) puts a business ID on the current span; a no-op without tracing or a span. `SendTransfer` tags `flowpay.transfer.id` (`SendTransfer.TRANSFER_ID_ATTRIBUTE`) right after recording either outcome.**
- Why a platform helper, not `Tracer` in the use case: one line at the call site, null-safety in one place, and the next feature (Pots in M3) reuses it.
- Why in `SendTransfer`, not the controller: controllers are endpoints only, and the ID exists only once the use case records the Transfer. An idempotent replay never reaches the use case, so its span carries no ID; the original request's span does.
- Who: Claude (S-15.4 delegated the mechanics).

**I-17.2 Per-hop trace tests: wallet-service `transfer.api.TransferTraceTest` (a request with a `traceparent` → the Transfer's span carries its ID in that trace, Completed and Declined, and the outbox row's `traceparent` is in it), notification-service `inbox.api.TransferTraceTest` (a Transfer event with a `traceparent` → a consumer span whose parent is the producer's span). They read finished spans from `RecordingSpanExporter`, a new platform test fixture Boot exports to like any `SpanExporter` bean.**
- Not re-tested: the outbox column → Kafka header hop. wallet's Debezium connector config equals kyc's but for names, and kyc's `OutboxRelayTest` proves that hop.
- Checked: removing the tag call fails both wallet tests.
- Who: Claude.

**I-17.3 notification-service now logs one INFO line per new Notification: recipient Customer ID, type and source event ID, never the body (Handles, the sender's note). Before, it logged only the duplicate case at DEBUG.**
- Why: found by the live run. Tempo showed the trace crossing both services, but Loki had no notification-service line for it, so "logs for that Transfer" could only show wallet-service. A consumer that changes state logs it, as wallet-service's use cases do.
- Who: Claude.

**I-17.4 Bruno: Money has six subfolders (1 B signs up, 2 C signs up and fills up, 3 A sends, 4 B receives, 5 C a stranger, 6 Prove the trace). B's and C's folders carry their own OAuth2 config (`credentials_id` `customer-b` / `customer-c`), and every login URL has `prompt=login`. A collection pre-request script sets `{{newKey}}`, a fresh UUID per request, for `Idempotency-Key`. Folder 6 polls Grafana's datasource proxy (`uid/tempo`, `uid/loki`) for up to 90 s, because search lags ingestion.**
- Verified live (2026-11-13) with Bruno CLI 4.3.0 against the compose stack and the three services, on a copy of the collection with bearer tokens from a throwaway script that drives Keycloak's login form for `flowpay-bruno` (the browser flow can't run in the CLI). Run 1 found I-17.3 (43/44); run 2 passed 43/43 with B's and C's KYC at 409 and C's fill skipped, which proves the folder reruns.
- Who: Claude.
- Amended by I-17.5: eight subfolders now, not six.

**I-17.5 Bruno Money has eight subfolders, at most 10 requests each: 1 B signs up, 2 C signs up and fills up, 3 A sends, 4 A is refused, 5 A checks Activity, 6 B receives, 7 C a stranger, 8 Prove the trace. Computed amounts and PANs go into the body as variables (`{{cGap}}`, `{{overBalance}}`, `{{bPan}}`), so the request shows what is sent. Waits are only as long as measured: My Wallet after a new KYC 1.5 s (submit to Wallet measured 0.9–1.0 s); Notifications wait for what is left of 1.5 s since the last `POST /v1/transfers`, which a collection post-response script records (Transfer to Notification measured 0.3–0.8 s), so none when run by hand. Folder 5 pages A's Activity 2 at a time through `nextCursor` and checks a forged cursor is 422 `VALIDATION_FAILED`.**
- Why: the user found the original folder 3 (16 requests) "an absolute forest" and the fixed 2–3 s sleeps looked like slow endpoints (the server answers in 14–38 ms, measured in Tempo). A body built in a script showed `0.00` in the app while sending ₹2,00,000.
- Rejected: polling the Notifications endpoint with `bru.sendRequest` (more script for a sub-second wait).
- Verified: the user ran every folder by hand (2026-11-16), then the whole Money folder in the Runner, all green.
- Who: user (split, paging check); Claude (layout, waits).

**I-17.6 A concurrency test owns its threads: every party that waits at a barrier runs on a thread of its own (`TestBarriers.runAtOnce`), never on `CompletableFuture.supplyAsync` without an executor.**
- Why: M2's first CI run failed `TransferAcceptanceTest.theSameKeyTwiceAtOnceMovesTheMoneyOnce` and `SendTransferLockOrderTest` on #44–#47. The common pool has CPUs − 1 threads, and a timed `CyclicBarrier.await` gets no compensating thread, so on a small runner the first party held the only thread at the barrier and the second never started (TimeoutException after 10 s). Laptops have enough cores to hide it. Reproduced locally with `-Djava.util.concurrent.ForkJoinPool.common.parallelism=1`; with the fix the full build passes under that flag (720 tests). Test-only: `src/main` untouched.
- Fix: bbbcd8b on `m2/transfer` (`runAtOnce` brought down from `m2/limits` unchanged), merged forward through `m2/e2e`.
- Not changed: `ProvisionWalletTest`'s race (M1) and `IdempotencyTest` use untimed waits, which the pool compensates; they pass under the flag. Moving them to own threads is cleanup for the code walkthroughs.
- Also seen: #41 failed once to start the Kafka test container on the runner; a rerun passed.
- Who: Claude.

## I-18. Cleanup after M2 (branch `cleanup/no-optional-params`)

**I-18.1 No parameter is an `Optional`: not a method's, a constructor's, or a record component's. A value that may be absent is a parameter annotated `@Nullable` (JSpecify, `org.jspecify.annotations.Nullable`, already on the classpath through Spring 7), with "or null" in its javadoc. `Optional` stays where it belongs: as a return type, for "may find nothing".**
- Why (the user: "none of method arguments should take Optional … a nullable decorated method is still fine"): an `Optional` argument makes every caller wrap and every callee unwrap, and it still doesn't keep out a `null` `Optional`. Here it was worse: `Transfer` stores its note as nullable and every reader checks `== null`, so the `Optional` existed only in transit, built by `TransferRequest` and discarded by `note.orElse(null)` in `Transfer`'s factories.
- How it happened: `TransferNote.fromInput` rightly returns `Optional`, and Claude passed that result down the chain instead of unwrapping it at the API's edge. Found by the user.
- Changed: `TransferRequest.transferNote()` unwraps at the edge; `SendTransfer.send` / `complete` / `decline` and `Transfer.completed` / `declined` take `@Nullable TransferNote`; `GetTransfer.View.decline` is a `@Nullable SenderDecline` (it was a record component, which is a constructor parameter); kyc-service's `GetCurrentKycApplication.CurrentApplication.canResubmitAt` is a `@Nullable Instant` (M1, same pattern). Tests pass `null`.
- Kept: `Optional` return types (`TransferNote.fromInput`, `Transfer.decline()` / `senderDecline()`, `TransferChecks`, repository finders, `GetTransfer.get`, `GetCurrentKycApplication.handle`).
- Rejected: a "no note" `TransferNote` value (a null object). Absence is not a note, and the database stores it as NULL.
- Not done: `@Nullable` on fields that were already nullable and documented by javadoc only (`Transfer`'s `note`, `declineReason` and others). That's a separate decision about annotating nullability across the project.
- Who: the user (the rule); Claude (the change).
- Recurred 2026-11-21 (#53): `HandlePaymentEvent.handle(RefundChanged, Optional<TopUp>)`, the same slip (a finder's `Optional` passed down instead of unwrapped). Found by the user. Fixed to `@Nullable TopUp` (3973644, `m3/refund`), and now enforced: `ArchitectureRules.noOptionalParameters` (ArchUnit, shared by all four services) fails the build for any method, constructor or record component taking an `Optional`, generated jOOQ excepted. The rule was checked to fail on the unfixed code. A rule only in prose had been broken twice, so it became a check.

**I-18.2 `@Nullable` goes only where null is a legitimate value. Every main package is `@NullMarked`, so an unannotated type means non-null, and NullAway enforces it at compile time.**
- The rule (the user): annotate `@Nullable` only where absence is a real case: a business absence ("no note", "no cooldown", "not decided yet") or an optional input (an optional query parameter, an unset config property). Where null could only come from a bug, leave the parameter unannotated and fail fast (`Objects.requireNonNull`). Claude added: null means "absent" only. A state ("unlimited", "pending") gets its own type, not a null.
- `@NullMarked` placement (the user asked for "the top-most level"): JSpecify's `@NullMarked` applies to a package, a class or a JPMS module. Java packages aren't hierarchical, so annotating `io.github.technoflask.flowpay` doesn't reach its sub-packages, and the project uses no `module-info.java`. So there's one `package-info.java` per main package: 50 in all (48 new, 2 that already existed edited). Test code isn't marked: tests pass null on purpose to test the guards.
- Enforcement (Claude's tooling call): NullAway 0.14.4 on Error Prone 2.52.0 (Gradle plugin `net.ltgt.errorprone` 5.2.0), configured in `java-conventions`. `disableAllChecks` turns off every other Error Prone check, so the build gains this one check and no other. `NullAway:OnlyNullMarked` keeps unmarked code, such as jOOQ's generated classes, out of scope. It runs on `compileJava` only, and a violation is an error. Without a checker, `@NullMarked` is documentation only: javac ignores it. JSpecify 1.0.1 is now an explicit `implementation` dependency of every module. `libs/money` stays framework-free (ADR-0004): JSpecify is annotations only.
- What it found, before any fix: 23 reports in `libs/platform`, then 46 in the services, plus 6 more that appeared after the first fixes. Nearly all were documented-nullable fields with no annotation: `Transfer`/`Funding` decline reason, limit value, note, journal entry; `KycApplication.rejectionReason` and `decidedAt`; `Notification.readAt`; the Activity and Inbox paging cursors (`before`, `next`, `nextCursor`); response DTO fields; `ConstraintViolation.constraint` and `table`; `ConsumedEvent.time`; `Environment.clientIp`; the `TransferCompleted.note` contract field; and the KYC crypto properties, which are unset until validated.
- Fixes that were more than an annotation:
  - Idempotency: `StoredKey`'s response columns are honestly nullable (that's how the table is). `replay` now checks them and builds a non-null `StoredResponse`, and the codec decodes that instead. Encode and decode are now symmetric.
  - `PlatformExceptionHandler.handleUnexpected`: there was a real bug-in-waiting. `Optional.map(respond(...))` turned Spring's null (the response was already committed) into "no answer", which would log a database failure as unhandled. It's now an `if`.
  - `ValidationViolations`: a constraint without a message gets "is invalid", and a parameter without a name gets `arg<index>`. Before, a null went out in the JSON. Both are unreachable today: every constraint has a message, and the build compiles with `-parameters`.
  - `Pan.parse(null)` throws "is required" itself.
  - `ResilientIdentityRegistry` unwraps `requireNonNullElse(e.getCause(), e)`.
  - `RetentionPurgeSchedule.executor` is `@Nullable` (null means stopped). It's assigned only after scheduling succeeds.
  - Micrometer's `Propagator.Setter` gets a lambda instead of `Map::put`, because its carrier argument is `@Nullable`.
  - `Funding.requireDeclineReason()` gives code paths that know a Funding is Declined its reason. For "this Limit decline carries its value", the `*DeclinedProblem` classes use `requireNonNull`.
- Rejected:
  - One `@NullMarked` at the root package: it doesn't cover sub-packages.
  - A `module-info.java` per module, just for `@NullMarked`: it would bring in JPMS, which Spring Boot apps here don't use.
  - `@Nullable` without a checker: the annotations would drift from the truth again.
  - Running Error Prone's full default check set alongside: that's a separate decision, and with `-Werror` it would turn unrelated warnings into a broken build.
  - NullAway's JSpecify mode (generics): stricter than needed for now.
- Cost: about 1–2 s of compile time per module. A new package needs its own `package-info.java`, and NullAway doesn't remind you if it's missing, because unmarked code is simply unchecked. Request DTOs are still a boundary: Jackson can put null into a non-null component, and `@NotNull` validation is what guards them.
- Who: the user (the rule, top-level coverage, fix the warnings); Claude (`package-info` per package, NullAway, the fixes).

**I-18.3 Inside a role package, two named sub-packages: `api/dto` for the wire shapes (request and response records, their validation annotations, the Activity cursor codec) and `usecase/exception` for what use cases throw. ArchUnit keeps `api.dto` to the HTTP edge, and fails the build for any package that isn't `@NullMarked`.** Branch `cleanup/package-layout` (stacked on `cleanup/no-optional-params`).
- Why (the user): a flat `api/` mixed controllers, exception handlers and DTOs, and the exceptions were scattered among the use cases. Where a file sits should tell you what it is, without opening it.
- Moved (all three services, every feature): kyc `KycApplicationResponse`, `SubmitKycApplicationRequest`; notification `NotificationResponse`, `NotificationNotFoundException`; activity `ActivityResponse`, `ActivityCursor` (with its test); funding `FundingRequest`, `FundingResponse`; transfer `TransferRequest`, `TransferResponse`, `ValidNote`, `HandleNotFoundException`, `SelfTransferException`; wallet `WalletResponse`, `LimitsResponse`, `MoneyResponse`, `AmountInput`, `HandlesExhaustedException`, `WalletNotProvisionedException`.
- Stayed in `api/`: controllers, exception handlers, event listeners, and the problem builders (`*Problems`, `*DeclinedProblem`): they're error mapping that sits beside the handlers, not data shapes. `ValidCursor` stays too, because it annotates a controller parameter. `ConsumedPayloads` (notification) stays, because it's the listener's reading of event payloads, not an HTTP shape. kyc's `EvidenceDecryptionException` and `IdentityRegistryUnavailableException` stay in `crypto/` and `registry/`, because they're thrown by those adapters, not by a use case.
- The cost (Claude raised it before the move): a Java sub-package is a separate package, so the DTOs, which were all package-private, became `public` (records, factories, accessor methods; `HandlesExhaustedException`'s constructor too). New rule `apiDtosStayInTheApi`: no class outside `..api..` may use `..api.dto..`, which restores the guarantee package-private gave. Any feature's `api` may use another's `dto` (funding and transfer use wallet's `MoneyResponse` and `AmountInput`). Same trade as I-1.1.
- New rule `everyPackageIsNullMarked`: every class outside generated jOOQ sits in a package with `@NullMarked`. This closes the gap I-18.2 left (NullAway skips an unmarked package without a word). Checked by hiding one `package-info.java`: the rule failed, naming the package. Both rules are in `libs/architecture`, so every service's `ArchitectureTest` runs them. They don't cover `libs/*`, which have no `ArchitectureTest`.
- Rejected: `dto/request` + `dto/response` (with one request and one response per feature, two sub-packages of one file each are more navigation, and the suffixes already split them); leaving the DTOs flat (the user wanted the grouping; the visibility loss is covered by the rule).
- Who: the user (the grouping); Claude (one `dto` level, what counts as a DTO, the two rules).

**I-18.4 Persistence returns facts; the use case builds what a policy reads. Nothing under `..persistence..` may use `platform.authz` or `Authorizer` (ArchUnit, every service).** Branch `cleanup/package-layout`.
- Why (the user, reading `findForParty` in the code walkthrough): persistence is the database seam and authz is the application's own authorization. Each must be replaceable without touching the other. Swapping jOOQ for JPA shouldn't touch authz, and a new policy input shouldn't change a query's return type. "Use case should get the facts/data from persistence, and then inside use case methods we do our stuff."
- What was wrong: the Activity queries returned `ListedTransfer(item, TransferResource)`, with the resource built in persistence by `TransferParties.resource(row)`. So the jOOQ layer chose the policy's input projection (I-16.3's shape). The `get` path already did it right: `findForParty` returns `WithParties` (facts), and `GetTransfer.resourceOf` builds the resource.
- Now: `ListedTransfer(item, senderCustomerId, recipientCustomerId, TransferStatus status)`, filled by `TransferParties.listed(item, row)`. `ShownTransfers.resourceOf` builds the `TransferResource`, the same way `GetTransfer` does. `TransferParties` keeps only the aliases, the join and that row reader.
- Also in this change: `findForParty` reuses `TransferParties`' aliases and join instead of its own copies, names its two `Condition`s, and maps rows in a `withParties` helper.
- New rule `persistenceKnowsNoAuthorization` in `libs/architecture`, so kyc, notification and wallet all run it.
- Rejected (Claude first proposed it): moving the resource construction *down* into `findForParty` to remove `GetTransfer.resourceOf`. That would have spread the leak instead of removing it.
- Still open, same principle: `SentTransfersQuery` applies `SenderDecline.reasonFor` (what a sender may be told), a business rule, while building the `ActivityItem`. It's not authz, so the rule doesn't catch it, but it's the use case's job. It's for the walkthrough of those classes.
- Who: the user (the principle and the fix); Claude (the shape, the rule).

**I-18.5 `SendTransfer.send` reads as its steps: `findParties`, `checkBeforeLocking`, `lock`, `checkUnderLocks`, then `decline` or `complete`. `lock` reads both Main Balance ids before it locks.** Branch `cleanup/package-layout`.
- Why (the user, in the walkthrough): `send` had too many moving parts and indirections to follow. The top level should be a few well-named steps. The comments moved into each step's Javadoc, the facts builders got named locals, and `Parties` warns that its statuses are from before the locks.
- `lock`: the sender's id was read before the lock and the recipient's after, from the locked set. The user asked why the two differ. Answer: no reason. A Ledger Account's id never changes and the account is never deleted, so reading it before the lock can't go stale. Now both are read first. Cost: one extra indexed lookup per Transfer, small next to the row locks. The user: "if the cost isn't very drastically high, then do it."
- Who: the user (the step split, the symmetry); Claude (names, order, Javadoc).

**I-18.6 The Activity queries return stored Transfers (`TransferWithParties`); the use cases build the `ActivityItem` and decide what a sender sees. This closes I-18.4's open item.** Branch `cleanup/package-layout`.
- Why (the user): "persistence should only do DB related things, never business related logic." `SentTransfersQuery` applied `SenderDecline.reasonFor` while building the item, which is a business rule.
- Now: `SentTransfersQuery`, `ReceivedTransfersQuery` and `findForParty` all select `TransferParties.COLUMNS` (the whole `transfer` row plus both Customer ids) and map rows through `TransferParties.withParties` into one record, `TransferWithParties(Transfer, senderCustomerId, recipientCustomerId)`. `ShownTransfers.allowed` asks the policy and returns the `Transfer`s. `SentTransfersActivity` builds `ActivityItem.sent` and gets the shown reason from `Transfer.senderDecline()`, the same path `GetTransfer` and the event use, so the three can never differ. `ReceivedTransfersActivity` builds `ActivityItem.received`. The `TransferStatus → ActivityItem.Status` switch moved with it. Persistence no longer imports `ActivityItem` or `SenderDecline`.
- Also: `ListedTransfer` and `TransferRepository.WithParties` were the same idea in two shapes. Both are replaced by `TransferWithParties`, and the duplicate row mappers are gone.
- Cost: the Activity queries now read every `transfer` column (note, limit value, wallet ids, journal entry id), not just what the list shows. That's a few bytes per row on a page of at most the Activity limit. Neither query was index-only (both already fetched the handle and amount from the heap), so the plan doesn't change.
- Rejected: keeping a narrow projection and putting the precise reason on `ListedTransfer`. That would have kept two shapes and two mappers to fix one line.
- Not a rule: "persistence applies no business rule" is too broad for ArchUnit. `persistenceKnowsNoAuthorization` stays the only guard.
- Who: the user (the principle); Claude (the shape).

**I-18.7 Funding's Activity source has the same seam: `FundingActivityQuery` (persistence) returns `Funding`s, and `FundingActivity` (now in `funding/usecase`) builds the `ActivityItem`.** Branch `cleanup/package-layout`.
- Why: `FundingActivity` was an `ActivitySource` sitting in `funding/persistence`. It built `ActivityItem.funding` and mapped `FundingStatus → ActivityItem.Status` inside the query, which is the I-18.6 problem again. Claude noticed it in the use-case walkthrough; the user: "funding one should be moved."
- Now: `FundingActivityQuery.page` does `selectFrom(FUNDING)` with the same paging, and maps rows into the domain `Funding`, so its CHECK rules run on read. `FundingActivity` is a `@Service` that calls it and builds the items. Funding goes through no policy (it's always the caller's own money), so there's no `ShownTransfers` equivalent, and the reason is shown as recorded.
- Also: `SenderDecline.reasonFor` became private. Its only outside caller was the old `SentTransfersQuery`, removed in I-18.6.
- Cost: the query reads every `funding` column (limit value, journal entry id). The rows are small, and the query was never index-only.
- Who: the user (to move it); Claude (the shape, matching I-18.6).

## I-19. Temporal and payment-service skeleton (#49, branch `m3/temporal-skeleton`)

**I-19.1 Kafka is opt-in in `libs:platform`: the Kafka starter is `compileOnly` there, `EventConsumerAutoConfiguration` is `@ConditionalOnClass(name = "…KafkaOperations")`, and kyc, wallet and notification declare `spring-boot-starter-kafka` themselves.**
- Why: S-17.7 says payment-service has no Kafka dependency, but the platform exposed Kafka as `api`, so every service got it. The condition names the class as a string so it is checked before any Kafka type in that class is loaded.
- Rejected: excluding `KafkaAutoConfiguration` in payment-service (Kafka still on its classpath, so "no Kafka dependency" would be false); a separate `platform-events` module (a bigger split for one service).
- Who: Claude.

**I-19.2 The wallet activity contract: `WalletActivities` (`OpenFunding`, `FundWallet`, task queue `wallet`). `OpenFundingRequest(topUpId, customerId, amount, currency)`; `FundWalletRequest(topUpId)` only; each result is an `Outcome` enum plus a `@Nullable declineCode`.**
- Why `FundWallet` takes no amount: the amount is fixed when the Funding is opened (S-17.6, layer 2), so a caller can't complete a Funding for more than it opened.
- Why enum + code, not a sealed result type: a sealed type needs Jackson type ids stored in workflow history, which is one more thing that must never change. Amount and currency are strings, as in events (ADR-0004), so `libs:contracts` stays free of `libs:money`.
- Versioning rule added to S-17.4: an enum never gains a constant an older reader can't parse (Jackson fails on unknown constants), so a new outcome is a new activity.
- Open for #50: the shapes can still change until something ships, because no workflow has run yet. `CancelFunding` is #50's.
- Who: Claude.

**I-19.3 Workers come from the Temporal starter's auto-discovery (`spring.temporal.workers-auto-discovery.packages`), not explicit worker lists. In #49 neither service registers anything, so neither polls (S-17.8). #50's `@ActivityImpl(taskQueues = WalletActivities.TASK_QUEUE)` creates wallet's worker.**
- Why: the queue name is then written once, as the contract's constant, not repeated in YAML.
- Who: Claude.

**I-19.4 Local Temporal: `temporalio/server:1.32.2` (the image without auto-setup), `admin-tools` for a schema job and a namespace job (`default`, 72h retention), `ui:2.58.1` on `127.0.0.1:9233`, frontend on `127.0.0.1:7233`. Java SDK and starter are 1.41.1.**
- Why no auto-setup image: it's deprecated, and doing the setup ourselves shows the schema tool and versioned schema, as S-17.1 wanted.
- Port 9233 follows the env file's rule (containers that default to 8xxx move to 9xxx). The healthcheck is `nc -z` because the server image has no Temporal CLI. The server reads an empty `dynamicconfig.yaml`, which it requires.
- Risk checked: the starter is built against Spring Boot 2.7, but it starts and runs the test server on Boot 4.1 without problems.
- Who: Claude.

**I-19.5 payment-service ships a baseline `V1__payment.sql` (`SELECT 1`) and no tables. The Top-up table comes with #51.**
- Why: `migrate-payment` needs a directory git can track, and Flyway's history then starts at 1. Creating `top_up` now would answer #51's open questions (states, names) early.
- Who: Claude.

**I-19.6 Tests: every Spring test context in wallet- and payment-service runs Temporal's in-process test server (`spring.temporal.test-server.enabled` in `src/test/resources/config/application.yml`, the pattern kyc-service already uses). `WalletActivitiesContractTest` in payment-service is S-17.8's caller half: a test-only workflow on its own queue calls a recording fake on queue `wallet`, through Temporal's JSON round trip, both outcomes. notification-service's `ClasspathTest` fails if the Temporal SDK ever reaches it.**
- Not in #49: S-17.8's wallet half (the real adapter and use case against Testcontainers) needs the adapter, which #50 builds.
- Who: Claude.

## I-20. Funding lifecycle in code (#50, branch `m3/funding-lifecycle`, stacked on `m3/temporal-skeleton`)

**I-20.1 Step 1, schema `V4__funding_lifecycle.sql` (e4019d5). Local Postgres volume wiped (S-18.7); V1–V4 apply on an empty database.**
- `limit_tier.funding_maximum` / `funding_limit` are added nullable, filled for `REGULAR`, then set NOT NULL: V3's seeded tier row survives the wipe, so a NOT NULL column without a default would fail on it.
- `funding.id` drops its default (S-18.8).
- `wallet_app` gets `UPDATE (status, decline_reason, limit_value, journal_entry_id, settled_at)` on `funding`, and nothing more. Amount, Wallet and `created_at` stay immutable; Journal Entries stay insert-only. The column grant is also what `SELECT … FOR UPDATE` needs (S-18.4's row lock).
- `FundingRepository.insert` sets `settled_at = created_at` until step 2 replaces it, so the build stays green between steps.
- Who: Claude.

**I-20.2 Two Funding Limit decline codes, not one: `WALLET_FUNDING_MAXIMUM_EXCEEDED` (a single top-up) and `WALLET_FUNDING_LIMIT_EXCEEDED` (the window), each with the Limit's value in `limit_value`.**
- Why: Transfer already splits `WALLET_TRANSFER_MAXIMUM_EXCEEDED` from `WALLET_OUTFLOW_LIMIT_EXCEEDED`, and the Customer's next step differs: a smaller top-up vs waiting for the window. #50's text names only the window code.
- Who: Claude. Your call to collapse them. Recorded in section 0 (0.26).

**I-20.3 `funding.settled_at` (null ⇔ PENDING, `ck_funding_settled_at`), not decided in the session.**
- Why: a status that changes after insert loses when it changed; COMPLETED has the Journal Entry's `posted_at`, but DECLINED by FundWallet and CANCELLED had no time at all. Activity still orders by `created_at` (S-18.11); `settled_at` is shown, never sorted on.
- Who: Claude. Your call to drop it.

**I-20.4 `ck_limit_tier_funding_order`: `funding_maximum ≤ funding_limit ≤ balance_cap`.**
- Why: same shape as Transfer's `ck_limit_tier_order`. A Funding Limit above the Balance Cap could never be reached by an empty Wallet, so the tier would be misconfigured.
- Who: Claude.

**I-20.5 Step 2, persistence (f46e045). `Funding` is immutable with transitions (`complete`, `decline`, `cancel`) that throw unless Pending, plus two factories: `pending` and `declinedAtOpening` (settled at creation, S-18.5). `FundingRepository` has `insert`, `find`, `lock` (`FOR UPDATE`), `settle`, `pendingOrCompletedSince` (Funding Limit) and `pendingTotal` (Balance Cap).**
- One `settle(Funding)` instead of three update methods: the domain already decides the outcome; persistence writes it. `settle` adds `WHERE status = 'PENDING'` and returns whether a row changed. The use case holds the row lock, so `false` there is a broken invariant, not a race; it's still checked in SQL so a stale caller can never overwrite an outcome (tested).
- `pendingTotal` has no time bound: a reservation lasts until it settles, however old (S-18.3). No partial index: a Wallet has few Fundings, all on `ix_funding_wallet`.
- `isLimit()` on the decline reason is an exhaustive switch, not `!= WALLET_NOT_OPEN`, so a new reason must say whether it records a Limit value.
- Interim, removed by later steps: the old FundWallet builds a Pending Funding with a fresh id and completes it at once; `FundingDeclinedProblem` throws for the two Funding Limit codes; Activity's query filters to Completed and Declined.
- The grant test asserts the root cause: Spring wraps Postgres' "permission denied" in `BadSqlGrammarException`.
- Who: Claude.

**I-20.6 Step 3, Open Funding (79077b7). The idempotency check runs after the Wallet lock, not before it as S-18.2's order lists.**
- Why: two runs of one top-up can overlap (an activity's timeout fires while the first run is still going, and Temporal starts a second). Checked before the lock, both see no row, queue on the lock, and the second insert hits `pk_funding`: an exception and another retry, which works but makes a PK violation part of the normal path. Checked under the lock, the second waits, then (READ COMMITTED, statement read after the wait) sees the committed row and returns it. Same rule as everywhere: every read that decides happens after the lock wait. `pk_funding` stays an Invariant breach. Tested with 8 concurrent runs of one top-up id.
- Cost: a retry takes the Wallet lock for a moment. Retries are rare.
- Who: Claude. Section 0 row 0.27.

**I-20.7 A retried Open Funding whose stored Funding has another Wallet or amount throws `FundingMismatchException`, writes nothing.**
- Why: a genuine retry repeats its input exactly (Temporal replays the same activity input). A difference means a caller bug or a forged request (S-17.6), the analogue of `IDEMPOTENCY_KEY_REUSED` for HTTP. Step 6 maps it to a non-retryable failure.
- Who: Claude.

**I-20.8 A Customer with no Wallet: `OpenFunding` throws the existing `WalletNotProvisionedException` and writes nothing (no row is possible: `funding.wallet_id` is a foreign key). What the activity returns for it is open until step 6.**
- Options for step 6: (a) a decline with code `WALLET_NOT_PROVISIONED` and no stored row, so payment-service ends the top-up before charging; (b) retryable, since provisioning is asynchronous (Kafka `KycVerified`) and may simply lag; (c) non-retryable, a broken invariant.
- **Decided (you, 2026-11-20): (a).** The activity returns `OpenFundingResult.declined("WALLET_NOT_PROVISIONED")`, nothing is stored, and the card is never charged. Same code the HTTP API already uses for this fact (0.19). Rejected (b): a Wallet that never appears would make the activity retry forever, and a lagging one costs the Customer one retry of the top-up, not money.
- Cost: this decline has no row, so it's the one Open Funding answer a retry could change (if the Wallet appears in between). Harmless: the workflow acts on the first answer it records, and nothing was reserved.
- Who: you (decline, no row); Claude (the options, the cost).

**I-20.9 Other details of step 3.**
- Check order inside the lock: Wallet status → Funding Maximum → Funding Limit → Balance Cap. Each decline is stored with the refusing Limit's value and appends `FundingDeclined`; opening appends no event (no money moved).
- `replay` answers Opened for any stored Funding that isn't DECLINED (Pending, Completed or Cancelled): opening it succeeded, whatever happened since.
- Open Funding takes no Funding Clearing lock (S-18.2): Open Fundings of different Wallets never wait for each other.
- Tests age Fundings with a migrator-only helper (`TestWallets.ageFundings`), since `wallet_app` can't change `created_at`; this is how a test holds money outside the Limit Window.
- Who: Claude.

**I-20.10 Step 4, FundWallet (cf0259b). `fund(topUpId)` runs S-18.4 as written: lock the Funding row; not Pending → its stored outcome, nothing written; lock Funding Clearing and the whole Wallet; re-read the status; post and complete, or decline `WALLET_NOT_OPEN`. No tier is read at all.**
- An unknown top-up id throws `FundingNotFoundException` (use-case level); step 6 maps it to the non-retryable `FundingNotFound` (S-18.5).
- `settle` returning false under the row lock FundWallet took itself is a broken invariant, so it throws `IllegalStateException` instead of returning anything.
- The Wallet is read by id (`WalletRepository.find`, new), since the Funding carries the Wallet, not the Customer. The Funding's amount sets the currency for `requireCurrency`.
- Who: you (S-18.4); Claude (exception, settle guard, find by id).

**I-20.11 FundWallet's result has a third case, `Cancelled`, instead of answering a Cancelled Funding as `Declined` (S-18.4 says "CANCELLED → declined").**
- Why (Claude): a Cancelled Funding has no decline reason (`ck_funding_outcome`), so `Declined(funding)` would carry a Funding whose `requireDeclineReason()` throws. The use case reports what is true; the activity adapter (step 6) decides how the contract shows it, where S-18.4's mapping still applies.
- Section 0 row 0.28.
- Who: Claude.

**I-20.12 Transfer's recipient Balance Cap check counts Pending Fundings through a new Limit port, `BalanceCapReservations.reservedFor(walletId, currency)`, implemented by `funding.persistence.FundingBalanceCapReservations` (delegates to `FundingRepository.pendingTotal`). `TransferChecks.RecipientFacts` gains `reserved`; the check is `held + reserved + amount ≤ cap`.**
- Why a port (your I-15.9 rule): Transfer and Limit never read Funding's table or know which statuses count; Funding answers. Named for what Limit needs (reserved headroom), not for Funding's statuses, as `WindowTotals` is.
- Why in Limit's domain package next to `WindowTotals`: the Balance Cap is Limit's notion; Transfer is only the first consumer.
- Safe under the recipient's whole-Wallet lock, which SendTransfer already takes and every Open Funding takes too (S-18.3). A Pending Funding settling meanwhile only shrinks the sum.
- Who: you (S-18.3, I-15.9 rule); Claude (port name and place).

**I-20.13 The dev trigger is deleted with everything only it used (S-18.6): `DevFundingController`, `FundingDeclinedProblem`, `FundingExceptionHandler`, the `funding/api` DTOs, `DevFundingAcceptanceTest`, `WalletAcceptanceTest`'s dev-profile 404 test, `FundWalletBalanceCapTest`, and Bruno's `2-c/03`, `2-c/04`, `3-a/01`. The `funding/api` package is empty until step 6 puts the activity adapter there (S-17).**
- `FundWalletBalanceCapTest` went because FundWallet no longer checks the cap; `OpenFundingTest` covers the cap and its concurrency, and `SendTransferLimitsConcurrencyTest` now races Transfers against Open Fundings into one Wallet (5 of 8 let in, held + Pending = cap).
- Bruno's Money folder docs now say money can't come in until #56.
- Who: you (delete, S-18.6); Claude (what goes with it).

**I-20.14 Tests fund Wallets through a test bean, `TestFundings` (Open Funding, then FundWallet), not the old static `TestWallets.fund/funded`. `fund(wallet, amount)` takes any amount: it splits it into top-ups of at most the Funding Maximum and, only when the next would pass the Funding Limit, ages the Wallet's earlier Fundings out of the window first.**
- Why: many tests need a Wallet holding ₹1,00,000–₹2,00,000, more than one top-up (₹50,000) or one day (₹1,00,000) allows. Ageing only when needed leaves small fundings untouched, so tests that check Activity order or times see no shifted rows.
- Why a bean, not more static helpers: it needs six collaborators; passing them at every call site was the old shape's cost.
- Also `open` (leave Pending), `declined` (Open Funding must decline) and `attemptOpen` (either).
- Who: Claude.

**I-20.15 Cancel Funding (6dc6377): `CancelFunding.cancel(topUpId)` locks the Funding row, cancels it if Pending, and returns the `Funding` as it now stands. It returns the domain value, not a result type: S-18.9 asks for the status either way, and the Funding carries it. Unknown id → `FundingNotFoundException`.**
- Why no sealed result like FundWallet's (Claude): every outcome has the same shape (a Funding and its status), and nothing differs per case but the status, which the step-6 adapter maps to `CancelFundingResult.Outcome`.
- Why no `FundingCancelled` event (Claude): no money moved, and no consumer reads an abandoned top-up from Wallet; payment-service's Top-up records the cancellation. Rejected: an event for symmetry with Completed/Declined, which would be a published contract nobody reads.
- Contract: `CancelFundingRequest(topUpId)`, `CancelFundingResult(Outcome outcome)` with `CANCELLED`, `COMPLETED`, `DECLINED`; its javadoc says what the workflow does with each (S-18.9). `WalletActivities.openFunding`'s javadoc no longer says "advisory, FundWallet checks again" (wrong since S-18.1/S-18.4): it now says the PENDING row reserves the headroom.
- Tests: the reservation is released (the Funding Limit admits again after a cancel); a retry, a Completed and a Declined Funding are returned unchanged; and a cancel racing FundWallet on one top-up (repeated 5 times) always leaves one settled Funding that both callers see, with money moved exactly when it is Completed. payment-service's contract test round-trips the new activity through Temporal.
- Who: you (S-18.9's behaviour); Claude (return shape, no event, contract shape).

**I-20.16 Step 6, the activity adapter (0b50f1e): `funding/api/FundingActivitiesAdapter`, `@Component @ActivityImpl(taskQueues = "wallet")`, maps each `WalletActivities` call to its use case and back. No rule lives in it (S-17.5).**
- Mapping: Opened → `OPENED`; Declined → `DECLINED` + its reason's name; `WalletNotProvisionedException` → `DECLINED`/`WALLET_NOT_PROVISIONED`, no row (I-20.8); FundWallet Completed/Declined as such; `FundWallet.Cancelled` → `DECLINED` (S-18.4, row 0.28); Cancel Funding → the Funding's status.
- Who: Claude (the mapping follows S-18.4, S-18.5, S-18.9, I-20.8).

**I-20.17 FundWallet on a Cancelled Funding throws a non-retryable `ApplicationFailure` of type `FundingCancelled` (a constant in `WalletActivityFailures`). Amends S-18.4's "CANCELLED → declined". Superseded first version (0b50f1e): `DECLINED` with code `WALLET_FUNDING_CANCELLED`; changed in the next commit.**
- Why (you, 2026-11-20, choosing from three options Claude laid out): the workflow cancels only after Stripe confirms the PaymentIntent cancelled (S-18.10), and a cancelled PaymentIntent can't succeed, so a FundWallet after it is a workflow bug or out-of-order delivery: a broken invariant, the third kind in S-18.5. A failure is loud and alerts; a decline would hide the bug as a business outcome. No money moves either way: FundWallet never posts for a Cancelled Funding.
- Rejected: (1) `DECLINED` + `WALLET_FUNDING_CANCELLED`, the first build: quiet, a refund with no alert, a made-up decline code for an impossible case. (2) a third `FundWalletResult` outcome `CANCELLED`: truthful, but a branch in every workflow for a case that can't happen.
- Cost: a race nobody foresaw becomes a failed workflow (refund and alert by hand, S-18.5) rather than a quiet refund.
- The use case still returns `FundWallet.Cancelled` (I-20.11): it reports the fact; the adapter decides it breaks the contract.
- Who: you (non-retryable failure); Claude (the options, the type name).

**I-20.17a (superseded by I-20.17 above) FundWallet on a Cancelled Funding answers `DECLINED` with code `WALLET_FUNDING_CANCELLED`.**
- Why a code at all: `FundWalletResult` sets `declineCode` exactly when DECLINED, and the workflow logs it. Why a new one, not `WALLET_NOT_OPEN`: that would claim a fact (the Wallet is closed) that isn't true. Callers already treat an unknown code as a generic decline, so the workflow needs no branch for it: DECLINED → refund, which is the safe answer if a charge somehow exists.
- When it can happen: only if the workflow funds after cancelling, which S-18.10 rules out (Stripe confirmed the cancel, so no charge). So it is a guard, not a path.
- Who: Claude (the code); you (CANCELLED → declined, S-18.4).

**I-20.18 Non-retryable failures have three types (four with `FundingCancelled`, I-20.17), named as constants in the contract (`WalletActivityFailures`): `FundingNotFound` (S-18.5), `FundingMismatch` (I-20.7) and `InvalidFundingRequest` (an unknown currency, an amount that doesn't parse, or a non-positive amount: `IllegalArgumentException` from parsing or Open Funding).**
- Why constants in `libs:contracts`: the workflow (payment-service) branches on `ApplicationFailure.getType()`; a string typed in two services drifts.
- Why `InvalidFundingRequest` is non-retryable (Claude, not in S-18.5): the same input fails the same way every time, and Temporal's default policy retries forever: a spin.
- Not mapped: an `IllegalStateException` from a broken internal invariant (a Funding with no Wallet, a Pending row that left Pending under its own lock). Those propagate and retry: they mean a bug or corrupted data, and an alert on the retrying activity is the signal. Revisit if one is ever seen.
- Who: Claude.

**I-20.19 The adapter test (`FundingActivitiesAdapterTest`, S-17.8's implementer half) runs the real adapter, use cases and Postgres behind a test-only workflow, on a Temporal test environment of its own. The workflow keeps the default retry policy, so a failure reaches it only if the adapter made it non-retryable; a retryable one would retry until the 5-minute run timeout and fail the test. A separate test checks the Spring context's worker for queue `wallet` (I-19.3).**
- Covers AC1 through Temporal: open, fund, open, fund on one top-up id → `OPENED, COMPLETED, OPENED, COMPLETED`, money in once.
- Why its own environment, not the starter's test server: the starter's worker factory is already started, so a test workflow can't be added to it; registering the adapter bean on a second environment tests the same code through the same serialization.
- Who: Claude.

**I-20.20 Step 7, the read side (f6c0867). Activity: `ActivityItem.Status` gains `PENDING` and `CANCELLED`; a Funding sits at its `created_at` whatever its status (S-18.11). `ActivityFilter` is passed to every `ActivitySource`; only Funding acts on it. `FundingActivity` (use case) chooses the statuses, `FundingActivityQuery` (persistence) only filters on the set it is given (I-18.4).**
- `?include=cancelled` is the only accepted value; anything else is a 422 `VALIDATION_FAILED` on `include`, like a bad `limit`, so a typo isn't silently ignored. A cursor stays valid with or without it: the order never changes, only which rows are in it.
- Why a record, not a boolean parameter (Claude): a bare `true` at three call sites reads as nothing; the record names it and has room for M3's Pots.
- Tests: a Pending Funding listed at once and in the same place (same `occurredAt`) after it completes, with a newer Transfer above it; AC4 (Cancelled hidden by default, shown with the parameter).
- Who: Claude (S-18.11 is yours).

**I-20.21 `GET /v1/fundings/{id}`: `GetFunding` finds the caller's Wallet, then the Funding, and returns it only if it is in that Wallet. No authz policy. Response: `id`, `amount`, `status`, `declineReason`, `limitValue`, `createdAt`, `settledAt`.**
- Why no policy (Claude): a Funding is always its owner's own money, with no field they may not see, so ownership is the whole rule (the I-18.7 reasoning for Activity). The 404 for a stranger, a missing id and a Customer with no Wallet is the same problem (tested, minus `instance`/`traceId`).
- Why two queries, not a join on `wallet` (Claude): Funding's persistence stays on its own table, and the ownership rule sits in the use case where it can be read (I-18.4).
- `limitValue` is shown: the Limit is the caller's own (S-13).
- Who: you (owner only, 404, S-18.11); Claude (shape, no policy).

**I-20.22 `GET /v1/wallets/me` limits gain `fundingMaximum`, `funding` ({limit, used, remaining}, used = Pending + Completed opened in the window), and the Balance Cap gains `reserved`: `{limit, held, reserved, remaining}` with `remaining = limit − held − reserved`, never below zero.**
- Why `reserved` (you, 2026-11-20, from: add a field / keep the shape and lower `remaining` / ignore reservations): `remaining` must match what the checks allow (S-18.3), and a separate field lets the app explain why the room is smaller than cap minus balance. Rejected: ignoring reservations (shows room a Transfer would be refused); lowering `remaining` silently (the numbers stop adding up on screen).
- Domain: `BalanceCapUse(limit, held, reserved)` replaces `LimitUse` for the cap; `LimitUse` is now only for windowed Limits.
- Limit reads Funding through a second narrow port, `FundingWindowTotals` (I-15.9). Funding answers both ports from one class, renamed `FundingBalanceCapReservations` → `FundingLimitTotals`; which statuses count stays in Funding.
- Who: you (`reserved`); Claude (the port, the rename).

**I-20.23 No OpenAPI spec exists in the repo; the step-7 plan listed one by mistake. The API is documented in the DTOs' javadoc (and Bruno), which step 7 updated.**
- Who: Claude.

**I-20.24 Step 8 (61522e1): CONTEXT.md gains Pending Funding, Funding Maximum and Funding Limit, Funding's statuses, the Balance Cap's reservations, and Activity's Pending/Cancelled rule; "Top-up" moves from "reserved for the future bank source" to Payment's card payment that causes a Funding. CONTEXT-MAP lists Cancel Funding. Bruno: My Wallet checks the new limit fields; onboarding gains a stranger's-Funding 404. Branch `m3/funding-lifecycle` pushed (stacked on `m3/temporal-skeleton`), no PR (milestones merge whole).**
- Acceptance criteria, each with its test: (1) twice = once: `OpenFundingTest`, `FundWalletTest`, `CancelFundingTest` retries and concurrent runs, and through Temporal `FundingActivitiesAdapterTest.aRetriedTopUpGetsTheSameAnswersAndMovesTheMoneyOnce`; (2) `OpenFundingTest.concurrentOpenFundingsCannotJointlyExceedTheFundingLimit`; (3) `CancelFundingTest.aCancelRacingFundWalletSettlesTheFundingOnce`; (4) `ActivityAcceptanceTest.aCancelledFundingIsHiddenUnlessAskedFor`.
- Totals: wallet 363, payment 10, kyc 244, notification 49 tests, all green.
- Still open: Bruno's money folders can't fund a Wallet until #56 (S-18.6); the workflow side of S-18.10 is #51's.
- Who: Claude.

## I-21. Top-up happy path in code (#51, branch `m3/top-up-happy-path`, stacked on `m3/funding-lifecycle`)

**I-21.1 Shared input code moves to `libs/platform`: `AmountInput` (from wallet's `wallet.api.dto`) to `platform.api`, used by Transfers and Top-ups; `IdempotencyProblems` becomes public, so the Top-up endpoint answers `IDEMPOTENCY_KEY_MISSING` / `_INVALID` / `_REUSED` exactly as `@Idempotent` does without using it.**
- Why: two services now take amounts from clients; a copy would drift. The key codes are part of the API contract (ADR-0012).
- Who: Claude.

**I-21.2 The request is `{amount}` only; `TopUp.CURRENCY = INR`, `TopUp.MINIMUM = ₹100.00`. Under the minimum: 422 `PAYMENT_TOP_UP_BELOW_MINIMUM` with a `minimum` money property, before anything is written, so the key stays free for a corrected request.** Row 0.29 is the currency question.
- Why 422 and a code (not a 400 field error): the minimum is a business rule like the Limits, not a format; the app shows the minimum from the problem.
- Who: Claude.

**I-21.3 Package layout: `topup.domain` (TopUp, TopUpState with its transition table, the `PaymentGateway` and `TopUpSaga` ports), `topup.persistence` (jOOQ, constraint registry), `topup.usecase` (StartTopUp, GetTopUp, AdvanceTopUp), `topup.workflow` (the workflow, its activities, `TemporalTopUpSaga`), `topup.api` (controller, problems), `stripe` (the adapter). Temporal and Stripe sit behind ports, so the use cases know neither (layer seams).**
- Who: Claude.

**I-21.4 Update-With-Start details (`TemporalTopUpSaga`): conflict policy `USE_EXISTING`; reuse policy `REJECT_DUPLICATE`; a fixed Update id (`await-start`) so a repeated request joins the first Update; wait stage ACCEPTED (the worker is in the same process, so acceptance is immediate), then the result with the bounded wait. A timed-out wait is `StillWorking` → 202. A closed workflow comes back as `WorkflowServiceException` with gRPC `ALREADY_EXISTS` (not `WorkflowExecutionAlreadyStarted`, found by `TopUpWorkflowTest`) → answer from the row.**
- Why `REJECT_DUPLICATE` too: a non-final row whose workflow failed (today only a FundWallet decline after payment, until #53) must never get a second run with a second Open Funding. Within Temporal's retention that guard holds; past it, only final rows are safe (S-19.2). Revisit with #53, after which every workflow ends in a final row.
- The workflow waits for `Workflow.isEveryHandlerFinished()` before it returns, so a repeated request's Update still in flight gets its answer.
- Who: Claude.

**I-21.5 Refusals: the workflow records REFUSED with Open Funding's code, so a Customer with no Wallet is 422 `WALLET_NOT_PROVISIONED`.** Row 0.30 asks whether that should be 409 per 0.19.
- Who: Claude.

**I-21.6 Where the `client_secret` lives: not in Postgres (S-19.8), but in Temporal: the `CreatePaymentIntent` activity's result is in the workflow's history, and the workflow holds it for the Query. Anyone with access to Temporal's database or UI can read it.**
- Why accepted: Temporal is internal infrastructure on the private network, like Postgres; the secret only lets someone confirm (pay) that one PaymentIntent with their own card, and it stops mattering once the Top-up is paid or cancelled. Temporal's data converter can encrypt payloads (a codec) if this ever needs closing; not built.
- Who: Claude. Flagged for you: S-19.8's "never stored" is true of our database only.

**I-21.7 A repeat of a final Top-up answers from the row: REFUSED → the same 422; FUNDED → 201 with the Top-up and no `client_secret` (there is nothing left to pay). A repeat while PAID still attaches to the workflow and gets the secret back.**
- Who: Claude.

**I-21.8 Stripe adapter: the PaymentIntent is created with `allowed_payment_method_types[0]=card` (what stripe-java 34.2.0's pinned API version calls the card-only list; the WireMock test pins it), `payment_method_options[card][request_three_d_secure]=any`, `metadata[top_up_id]`, `Idempotency-Key` = the top-up id, amount in paise. The SDK makes one attempt (`maxNetworkRetries = 0`) with 3 s connect / 8 s read timeouts, under the activity's 10 s start-to-close. Stripe's invalid-request, authentication/permission and idempotency errors → `PaymentGatewayRejectedException` → non-retryable `PaymentGatewayRejected`; any other `StripeException` → transient, Temporal retries.**
- Why one SDK attempt: retries in one place, visible in Temporal's UI; two retry layers multiply.
- No key configured (`STRIPE_SECRET_KEY` unset): the service starts and logs a warning; every PaymentIntent is refused non-retryably without a call. The SDK needs some key to build, so it gets a placeholder that is never sent.
- Open consequence: a non-retryable PaymentIntent failure fails the workflow and leaves the Funding PENDING (its reservation held) and the row CREATED; #52's cancel path is where that gets compensated.
- Who: Claude.

**I-21.9 Activity options for every activity the workflow calls: start-to-close 10 s; retry from 1 s, ×2, at most 1 min apart, unlimited attempts (S-18.10's numbers). The workflow logs through `Workflow.getLogger` (quiet on replay), not `@Slf4j`.**
- Who: Claude.

**I-21.10 Constraint categories (`TopUpConstraints`, docs/schema.md): `uq_top_up_idempotency_key` Expected (never raised: `ON CONFLICT ON CONSTRAINT`); key, amount and currency CHECKs Validation gaps; the rest Invariant breaches. `payment_app` may update only `state`, `refusal_reason`, `payment_intent_id`, `updated_at`.**
- Who: Claude.

**I-21.11 Tests: `TopUpStateTest`, `TopUpTest` (domain); `TopUpWorkflowTest` (8, Temporal test server via `TemporalTopUpSaga`: success, funded, repeat attaches, refused before any PaymentIntent, closed not restarted, slow → still working, foreign/duplicate signals, decline after payment fails); `StripePaymentGatewayTest` (5, WireMock: the request, paise, 400 → rejected, 500 → transient, no key → nothing sent); `TopUpAcceptanceTest` (11, HTTP + Postgres + Temporal test server, fake wallet worker and gateway: every #51 AC except the compose one).**
- Who: Claude.

**I-21.12 Rows 0.29 and 0.30 settled (you, 2026-11-20). One source of truth per fact, no copies of another service's strings:**
- Currency (option A): `POST /v1/top-ups {amount, currency}`, validated like a Transfer's (`AmountInput`); it flows request → row → workflow → Open Funding, which checks it against the Wallet. Supersedes I-21.2's constant. The ₹100 minimum is payment's own rule (Stripe, fees, card testing), so it stays in payment-service, once: `TopUp.minimumFor(Currency)`, an exhaustive switch, so a new `Currency` doesn't compile without a minimum. V2's `ck_top_up_amount` now checks only positive and scale (V2 edited in place, unmerged: a local compose DB that already ran it needs a reset). `ck_top_up_currency` keeps `'INR'`, the project's documented mirror of `Currency` (as every `ck_*_currency`). Below the minimum: 422 with `minimum` as data and a generic detail.
- Not built: Option A's currency mismatch as a decline (`WALLET_CURRENCY_MISMATCH`). With `INR` the only `Currency`, no mismatch can be constructed, so it would be untested dead code. Open Funding keeps its check (non-retryable `INVALID_FUNDING_REQUEST`); the decline lands with the second currency.
- Wording: `TopUpRefusedProblem` passes wallet-service's code through with one generic detail; the app words each code, as `FundingResponse` already says. No list of wallet's codes in payment-service.
- No Wallet (0.30): 409, by comparing with `OpenFundingResult.WALLET_NOT_PROVISIONED`, now the single definition in `libs/contracts`; wallet-service's `FundingActivitiesAdapter` and `WalletProblems` use it instead of their own strings. Every other refusal stays 422.
- Tests: `TopUpAcceptanceTest` gains the currency (missing/unknown → 422 `VALIDATION_FAILED`), the 409 and its repeat, and the same detail for different refusals. Full build 699 tests green (payment 43).
- Who: you (A, drop the wording, 409); Claude (the minimum's home, the mismatch deferral, the shared constant).

## I-22. Webhook and timeout in code (#52, branch `m3/webhook-timeout`, stacked on `m3/top-up-happy-path`)

**I-22.1 States: `TopUpState` gains FAILED (from CREATED) and CANCELLED (from AWAITING_PAYMENT). V2 is edited in place again (`ck_top_up_state`, and `ck_top_up_payment_intent` now requires a `pi_` on CANCELLED and forbids one on FAILED): still unmerged, so a local compose DB that ran the old V2 needs a reset. `AdvanceTopUp.fail` / `cancel`; its "already done" check now compares only the columns a move writes (cancel writes no `pi_`, the row keeps one).**

**I-22.2 Gateway: `PaymentGateway.cancelPaymentIntent` and `paymentStatus` return our own `PaymentStatus` (AWAITING_CUSTOMER for `requires_payment_method` / `_confirmation` / `_action`, PROCESSING, SUCCEEDED, CANCELED). Stripe's refusal to cancel (`payment_intent_unexpected_state`) is an answer, not an error: the adapter retrieves the PaymentIntent and returns its status. `requires_capture` (a manual capture we never ask for) is a non-retryable rejection. One `call()` maps Stripe's errors for all three calls. New activities `CancelPaymentIntent`, `GetPaymentStatus`.**
- Why retrieve instead of reading `error.payment_intent` from the refusal: one code path for "what is the status now", and the WireMock test pins both requests.

**I-22.3 Workflow: `Workflow.await(PAYMENT_WINDOW, () -> paid || canceled)`, then `settle()` returns SUCCEEDED or CANCELED and nothing else: a signal is used as is; otherwise cancel at Stripe; PROCESSING loops (timer → `GetPaymentStatus`, 1 min doubling to 1 h, alert at exactly the 10th check); AWAITING_CUSTOMER goes back to cancel. A cancel that answers AWAITING_CUSTOMER is impossible (Stripe cancels any `requires_*`) and fails non-retryable rather than spin without a timer. `createPaymentIntent` catching `ActivityFailure` with type `PaymentGatewayRejected` → `CancelFunding` → `MarkTopUpFailed` → Update answers `StartOutcome.failure()`. `CancelFunding` answering COMPLETED/DECLINED alerts and carries on. The Query returns the secret only while payable.**

**I-22.4 Alerts: `platform.Alerts.ALERT`, an SLF4J marker on an ERROR log, carrying the references. Used by the workflow (FAILED, processing after 10 checks, Funding not PENDING on cancel, decline after payment) and the webhook (mismatch, contradiction, no webhook secret).**
- Why a marker in `libs/platform`: one way to say "a human must look", shared by every service; a pager or log-based alert rule filters on it later. Not a metric yet: nothing scrapes alerts today.

**I-22.5 Incoming port: `PaymentEvents` in `topup.domain` (the twin of `PaymentGateway`), returning a sealed `PaymentEvent`: `PaymentChanged` (SUCCEEDED / CANCELED, `pi_`, top-up id from metadata, amount as `Money` or null for a foreign currency, plus the amount as sent for alerts) or `OtherEvent` (type and the `pi_` a refund or dispute names). `StripePaymentEvents` uses `Webhook.constructEvent` with a 5-minute tolerance (Stripe's default, `flowpay.stripe.webhook-tolerance`) and falls back to the lenient deserializer when the event's API version isn't the SDK's (events from `stripe listen` use the account's version).**

**I-22.6 Use case `HandlePaymentEvent` → outcome SIGNALLED, IGNORED, UNKNOWN_TOP_UP, MISMATCH, LATE, CONTRADICTS (also the event log's `outcome`). Match = the row's `pi_` and the exact `Money`. Signal via `TopUpSaga.tell`: Temporal's `WorkflowNotFoundException` (closed, or past retention) → false → re-read the row (PAID/FUNDED agree with succeeded, CANCELLED with canceled); `WorkflowServiceException` → `UnavailableException` → 503 `TEMPORARILY_UNAVAILABLE` with `Retry-After: 1`. Missing webhook secret → 500 `PAYMENT_WEBHOOK_NOT_CONFIGURED` + alert (our failure, so Stripe retries until it is set); bad/old/missing signature → 400 `PAYMENT_WEBHOOK_SIGNATURE_INVALID`.**

**I-22.7 Security: a second `SecurityFilterChain` in payment-service, `@Order(HIGHEST_PRECEDENCE)`, `securityMatcher("/webhooks/stripe")`, permitAll, stateless, no CSRF. The platform's chain still requires a bearer token everywhere else. The body is taken as a `String`, so nothing parses it before the signature is checked.**

**I-22.8 `V3__payment_event.sql`: `payment_event` (`evt_` primary key, type, `pi_`, top-up id without a foreign key so unknown Top-ups are logged too, outcome, received at); `payment_app` SELECT, INSERT. `pk_payment_event` is Expected (never raised: `ON CONFLICT DO NOTHING`).**

**I-22.9 API: the POST's `Failed` result → 500 `PAYMENT_TOP_UP_FAILED` with `topUpId` and `Location`; a repeat answers from the row (`StartTopUp.fromRow` now switches REFUSED / FAILED / else). `TopUpResponse` gains `failureCode` (the same constant, set only when FAILED). A repeat of a CANCELLED Top-up answers 201 with the row and no secret, like FUNDED (I-21.7).**

**I-22.10 Tests: `TopUpWorkflowTest` 14 (+6: unpaid → cancel at Stripe after the window then release; lost webhook caught by the cancel's `succeeded`; canceled signal needs no Stripe call; processing polled at exactly 1, 3, 7, 15, 31, 63, 123, 183 … minutes after the cancel, alert once at the 10th; processing that fails → cancel; Stripe refuses creation → Funding released, FAILED, Update answers failed). The fakes record the test server's skipped clock, so the schedule is asserted, not assumed. `StripePaymentGatewayTest` 8 (+3: accepted cancel, refused cancel → real status, status mapping). `TopUpAcceptanceTest` 16 (+2: FAILED path 500 and repeat, unpaid → CANCELLED). `StripeWebhookAcceptanceTest` 9 (new: same event twice funds once and logs once; canceled; bad, old and missing signature → 400 and nothing changes; mismatch → 200, not signalled, alert with references; unknown Top-up; refund logged IGNORED with its `pi_`; late consistent and late contradictory). Full build 719 tests green (payment 63).**
- A trap found: the Spring context's Temporal test server is shared, and a test that waits on a workflow result lets it skip time for every workflow, so other tests' unpaid Top-ups get cancelled. Assertions on shared fakes use `contains`, not `containsExactly`.
- Not covered by an automated test: real Stripe signatures and `stripe listen` (#56); the replay claim of S-20.3 (a changed timer constant on a running workflow) was not tested, as nothing deployed exists to replay.

**I-22.11 Not built (S-20.4): Continue-As-New for the forever-polling loop.**

## I-23. Refund on a declined Funding in code (#53, branch `m3/refund`, stacked on `m3/webhook-timeout`)

**I-23.1 Schema: a new `V4__refund.sql` (V3 is #52's `payment_event`), not an edit of V2. Renames `refusal_reason` → `wallet_decline_reason` (and `ck_top_up_refusal_reason` → `ck_top_up_wallet_decline_reason`; the column's grant follows the rename), replaces `ck_top_up_refusal` with `ck_top_up_wallet_decline` (a reason ⇔ REFUSED or a refund state), widens `ck_top_up_state` and `ck_top_up_payment_intent`, adds `refund_id` with `ck_top_up_refund` (required on REFUNDED, allowed on REFUND_FAILED and REFUNDED_MANUALLY, forbidden before) and `ck_top_up_refund_id` (`re_…`), and `payment_event.outcome` `REFUND_FAILED_LATE`.**
- `refund_id` is new, not in S-21 (Claude): the closed-workflow path (S-21.10) must check that a `refund.failed` is about *our* refund, and support needs the `re_` to find it in Stripe. Not unique: one Top-up has one PaymentIntent and a refund names its PaymentIntent.
- Unlike I-22.1, which edited V2 in place, a new migration: S-21.1's reason (local databases hold V2's checksum).

**I-23.2 Domain: `TopUpState` gains REFUNDING, REFUNDED (→ REFUND_FAILED), REFUND_FAILED (→ REFUNDED_MANUALLY), REFUNDED_MANUALLY and DISPUTED, final ones: REFUSED, FAILED, FUNDED, CANCELLED, DISPUTED, REFUNDED_MANUALLY. `TopUp` gains `refundId`. `TopUpRepository.move` takes a `Written` record (decline reason, `pi_`, `re_`) instead of one parameter per column, and gains `findByPaymentIntent`. `AdvanceTopUp` gains `refunding`, `refunded`, `refundFailed`, `refundFailedAfterSuccess`, `disputed`, each an activity on `TopUpActivities`.**

**I-23.3 `StartTopUp` answers from the row for every state past the start (new `TopUpState.isPastStart()`: all but CREATED and AWAITING_PAYMENT), not only for final states.**
- Why (Claude): REFUNDED and REFUND_FAILED aren't final any more, so with `isFinal()` a repeated POST would attach to a closed workflow and answer 202 "still working" forever, or to the 30-day watch and get the start's old `client_secret` back. The same was already true of PAID, so this also stops a repeated POST on a PAID Top-up from returning its `client_secret`. Behaviour change in #51's code.

**I-23.4 Gateway: `PaymentGateway.refund(topUpId, pi)` and `refundStatus(re)` returning `Refund(id, RefundStatus, failureReason)`, RefundStatus PENDING / SUCCEEDED / FAILED / CANCELED (`requires_action` is never a card's, so a non-retryable rejection). Stripe: `POST /v1/refunds` with `payment_intent` only (no amount: Stripe refunds what is left) and `Idempotency-Key: refund-<topUpId>`. Error code `charge_already_refunded` → list the PaymentIntent's refunds and adopt the newest pending or succeeded one; `charge_disputed` → `ChargeDisputedException` (activity: non-retryable `ChargeDisputed`). Activities `RefundPayment`, `GetRefundStatus`.**
- Not handled (Claude): a partial refund made by hand before ours. Our full refund would then refund the remainder, and the Top-up would show REFUNDED for the full amount. Partial refunds aren't in scope; #55's reconciliation compares amounts.

**I-23.5 Workflow: in `fund()`, a DECLINED FundWallet calls `Workflow.getVersion("refund-on-decline", DEFAULT_VERSION, 1)`; DEFAULT keeps #52's alert and `FundingDeclinedAfterPayment`. Version 1: `MarkTopUpRefunding` → `RefundPayment` (ChargeDisputed → DISPUTED + alert; PaymentGatewayRejected → REFUND_FAILED with no `re_` + alert) → wait while PENDING (S-21.7's loop: signal ends the wait, else timer → `GetRefundStatus`, 1 min doubling to 1 h, alert at the 10th check) → SUCCEEDED: REFUNDED, then `Workflow.await(30 days, failed)`; FAILED or CANCELED: REFUND_FAILED + alert with Stripe's reason.**
- Signals `RefundSucceeded`, `RefundFailed` (with Stripe's reason), `RefundCanceled` are kept per `re_` in a map, so a webhook that beats the activity's result isn't lost, and a refund from someone else is never read.
- Out-of-order webhooks (Claude): the more final answer wins (PENDING < SUCCEEDED < FAILED/CANCELED), since a success can turn into a failure, never back.
- One last `GetRefundStatus` when the 30 days end (Claude, beyond S-21.6): a lost `refund.failed` inside the window is still caught, at the cost of one call per refund.
- `TopUpWorkflow.StartOutcome.refusalReason` keeps its name: it is the start's Update result, recorded in histories, and it is a refusal.

**I-23.6 Webhook: `refund.*` events with status succeeded / failed / canceled become `RefundChanged` (by the refund's status, since `refund.updated` carries every change); a pending refund stays `OtherEvent`, IGNORED. `HandlePaymentEvent` finds the Top-up by `payment_intent` (S-21.12) and calls `TopUpSaga.tellRefund`. Workflow closed: a failure of the row's own `re_` on a REFUNDED row → guarded move to REFUND_FAILED + alert, outcome `REFUND_FAILED_LATE` (S-21.10); news agreeing with the row (succeeded ↔ REFUNDED; failed/canceled ↔ REFUND_FAILED, REFUNDED_MANUALLY) → LATE; anything else, including another `re_` → CONTRADICTS + alert. The webhook writes through the repository, not `AdvanceTopUp`: one use case doesn't call another.**

**I-23.7 Ops: `Action.SETTLE_TOP_UP_MANUALLY` on a new `TopUpResource(topUpId)` in `platform.authz`, policy `TopUpPolicies.settleManually`: `ops` → Allow, anyone else → `forbid("PAYMENT_OPS_ONLY")` (403; first `OPS_ONLY`, renamed per row 0.31). Use case `SettleTopUpManually` (enforce, then a guarded REFUND_FAILED → REFUNDED_MANUALLY, re-read) returns Settled / NotFound / NotRefundFailed; its own `ManualSettlementController` maps them to 200 (also on a repeat), 404 and 409 `PAYMENT_TOP_UP_NOT_REFUND_FAILED`. Not `@Idempotent`: it moves no money.**

**I-23.8 API: `TopUpResponse.walletDeclineReason`; `failureCode` is PAYMENT_TOP_UP_FAILED for FAILED and PAYMENT_REFUND_FAILED for REFUND_FAILED. `refundId` isn't shown. CONTEXT.md and `docs/schema.md` updated.**

**I-23.9 Tests: `TopUpRefundWorkflowTest` 11 (new: refunded then watched 30 days with one last look; reply lost and activity retried twice → one refund at the fake Stripe; wallet-service down → FundWallet retried, no refund; `refund.failed` days later → REFUND_FAILED + alert; lost late failure caught by the last look; pending polled, alert once at the 10th; failed signal while pending ends it without asking Stripe; dashboard cancel; disputed; Stripe refuses; replay of two histories recorded under #52's code, a decline and a funded Top-up, in `src/test/resources/histories/`). The replay test was checked to fail with the version guard removed. `TopUpWorkflowTest` 13 (the old decline test moved to the refund tests). `StripePaymentGatewayTest` 12 (+4: key and body, adopt the live refund, disputed, status mapping). `StripeWebhookAcceptanceTest` 11 (+2: refund outcome routed by payment → REFUNDED; late failure after close → REFUND_FAILED, repeat → LATE). `ManualSettlementAcceptanceTest` 4 (new). `TopUpPoliciesTest` 4 (new). Full build with `spotlessCheck` green: 860 tests.**
- The histories were recorded by a throwaway test against #52's workflow before any change, then deleted.
- Not covered by an automated test: real Stripe refunds and `stripe listen` refund events (#56).

**I-23.10 Saga refactor (S-21.13, b5fbb7a). `TopUpWorkflowImpl` keeps the steps, the `Saga`, the signal/Query handlers (delegating) and the pre-#53 replay branch, cut from 502 to about 230 lines. The rest moved into package-private classes in `topup.workflow`, one job each: `PaymentSettlement` (the payment window, the signals' flags, cancel/poll until SUCCEEDED or CANCELED, the `clientSecret` Query); `RefundCompensation` (`compensate`: REFUNDING → refund → await outcome → REFUNDED/REFUND_FAILED/DISPUTED; `watchForLateFailure`); `RefundNews` (the per-`re_` signal buffer and its ranking); `FundingRelease` (Cancel Funding, alerting on COMPLETED only); `StatusPolling` (the 1 min → 1 h backoff with the alert at the 10th check, shared by the payment and refund waits, previously duplicated); `ActivityStubs` (options and retry). The constants moved with their owners (`PaymentSettlement.PAYMENT_WINDOW`, `RefundCompensation.LATE_FAILURE_WINDOW`). `Saga` runs each compensation on a workflow thread via `Async.procedure`. In sequential mode it rethrows the original exception unwrapped, so an `ActivityFailure` still fails the workflow instead of wedging a workflow task (checked in the SDK 1.41.1 source and by a test).**
- Tests: the existing 24 workflow tests passed unchanged before any new test was added, the replay of both #52 histories included. New: the saga refunds, then releases (fake wallet now answers DECLINED after a declined FundWallet, like wallet-service); a compensation that throws stops the saga before the release and fails the workflow; a release finding COMPLETED alerts; `StatusPollingTest` 2; `RefundNewsTest` 5; a third recorded history, `refunded-by-saga.json` (OpenFunding … RefundPayment, MarkTopUpRefunded, CancelFunding, GetRefundStatus), replayed. That replay was checked to fail with the release moved before the refund. Full build green: 871 tests.

**I-23.11 Broken compensations hold (S-21.14, 673f383). New `RefundAttention` wraps `RefundCompensation` inside the saga's lambda: `attempt` catches `ActivityFailure` only; `holdForOps` marks REFUND_NEEDS_ATTENTION (best effort), alerts, and waits on `Workflow.await(REMINDER, ...)` in a loop, re-alerting each time it times out. `RefundCompensation.compensate` was split: `refunding` then `refund`, so a retry moves the row back first, answers the Update, then reruns `refund` without a second REFUNDING move. The operator's choice is a small `Decision` object; the Update handler sets it and awaits its `done` flag, which the main thread sets after the row move, so the endpoint can re-read the row. `TopUpWorkflow` gains Updates `RetryRefund` and `SettleRefundManually`, each with an `@UpdateValidatorMethod` that rejects unless `isAwaitingOps()`. Port: `TopUpSaga.decideHeldRefund(id, HeldRefundDecision)` → false on `WorkflowUpdateException` or `WorkflowNotFoundException`, `UnavailableException` on any other client failure. Use cases: `RetryTopUpRefund` (new) and `SettleTopUpManually` (REFUND_FAILED → row move as before; `mayHoldRefund()` states → the Update). They only ask the workflow in PAID, REFUNDING and REFUND_NEEDS_ATTENTION (`TopUpState.mayHoldRefund`). Marking is best effort, so a held workflow may sit behind a PAID or REFUNDING row. `FundingRelease` catches `ActivityFailure`, alerts, throws `StuckException`. `AdvanceTopUp` gained moves from several source states (tried in turn under the same guard), `needsAttention` and `refundedManually`; `refunding` also leaves the hold. `TopUpState`'s table moved from constructor arguments to an exhaustive switch, because the new state and REFUNDING point at each other. `OpsExceptionHandler` maps `UnavailableException` to 503 for the two ops controllers.**
- Tests: `BrokenCompensationWorkflowTest` 9 (held with the release waiting; fixed and retried → REFUNDED, then the release; retry breaks again → held twice, then settled; manual → REFUNDED_MANUALLY and the release, no Stripe refund; 24/48/72 h reminders; first move broke → held from PAID; marking broke → still holds; decision refused while running and once closed; broken release → workflow task failed, workflow RUNNING). Mutation-checked: with `attempt` rethrowing, 7 fail; with the release rethrowing the `ActivityFailure`, its test fails. `HeldRefundAcceptanceTest` 4 over HTTP with Postgres and the real workflow (customer sees PAYMENT_REFUND_FAILED, retry → 200 REFUNDING then 409; manual on a held refund → 200 REFUNDED_MANUALLY, repeat 200; 403 for the owner; 409 and 404). `TopUpStateTest` +1, `TopUpPoliciesTest` +3 rows. The #53 test "a compensation that breaks fails the workflow" was removed: the behaviour it pinned is what S-21.14 changed. All three recorded histories still replay. Full build green: 891 tests.
- Not shown by a test: the release *resuming*. The planned "fake that starts answering" test can't work, since the failure is in the history and replays the same way, and Temporal's in-memory test server has no workflow reset. Only a deploy or a reset resumes it (Claude's planning error, found while building).
- The alert on a broken release repeats on each workflow-task attempt. After the first, the SDK lets the task time out rather than report it, so in practice that's roughly every 10 s: alerting must dedupe on the Top-up id.

**I-23.12 The release retries (S-21.14 amended, 39d3d8d). `FundingRelease.cancelUntilAnswered` loops: call Cancel Funding; on `ActivityFailure`, alert on the first failure and when 24 h (`REMINDER`, shared with `RefundAttention`) have passed since the last alert, then `Workflow.sleep(StatusPolling.nextWait())`. The first-failure and success checks use the backoff's own count. Logs the number of failed calls once it is answered. `StuckException` is gone. No version bump: the changed commands only appear after a non-retryable Cancel Funding failure, and those histories exist only in tests.**
- Tests: `BrokenCompensationWorkflowTest` 10. The task-failure test was replaced by: the release resumes once the fake wallet answers (2 calls, workflow closes) and a release still failing after 50 h (24 h and 48 h alerts, 45 to 60 calls, still RUNNING). The planned "starts answering" test from I-23.11 now exists. Mutation-checked: with the loop throwing after one failure, both fail. Full build green: 892 tests.

## I-24. Disputes in code (#54, branch `m3/disputes`, stacked on `m3/refund`)

**I-24.1 The Disputed account (S-22.9; dcf68ff, 3e9800e). V5 adds the `DISPUTED` kind and `uq_ledger_account_disputed`, with no backfill. `ProvisionWallet` opens it beside the Main Balance in the same transaction, through `LedgerAccount.openDisputed` (it shares a private `openEmpty` with `openMainBalance`). Stale docs that named Pots as the second Customer account (`LedgerAccountRepository`, `schema.md`) now name the Disputed account. V3's "M3 adds 'POT'" comment stays: V3 has already run, and editing it changes its checksum.**
- Row 0.20 closed by `LedgerTest.whatAWalletHoldsCountsItsDisputedAccount` and `SendTransferLimitsTest.theRecipientsDisputedMoneyCountsTowardsTheirBalanceCap`. Both fail when either sum is narrowed to `MAIN_BALANCE` (mutation-checked). Money reaches Disputed through a test helper, `TestDisputes`, until the hold exists.

**I-24.2 The hold finds its Wallet through the Funding. `HoldForDispute` takes the dispute id, the top-up id and the disputed amount, and reads the Funding (its id is the top-up id) for the Wallet. It refuses, non-retryably (`DisputeHoldMismatch`), a Funding that isn't COMPLETED, an amount in another currency or more than was funded, and a retry with another top-up or amount. The row has a composite foreign key `(funding_id, wallet_id, currency)` → `funding`, made possible by a new `uq_funding_id_wallet_currency`.**
- Who: you (payment-service passes the top-up id, found from the dispute's `pi_`); Claude (the checks, the composite key).
- Why check at all (Claude): payment-service asks only for a FUNDED Top-up (S-22.1), so a non-COMPLETED Funding means the two services disagree. Holding anyway would move money the dispute never touched.
- No lock on the Funding: a COMPLETED Funding never changes.

**I-24.3 The ₹0 hold is kept (S-22.8 amended). `held_amount` may be zero, and `hold_journal_entry_id` / `resolution_journal_entry_id` are null exactly when it is (`ck_dispute_hold_hold_entry`, `ck_dispute_hold_resolution`). The use cases skip the posting.**
- You first asked why a ₹0 hold would exist at all. Claude: it's the "spent it before disputing" case, the one fraud looks like. The row is what stops a retry from measuring again after new money has arrived and holding money from after the dispute (S-22.3's "never grows"). You: keep it.
- Where the special case lives (Claude; you didn't specify): the domain's `holdsMoney()`, the use cases skipping the Journal Entry, and the CHECKs.
- Tested: `aRetryReturnsTheFirstHoldEvenAfterNewMoneyArrives`.

**I-24.4 The hold runs on a CLOSED Wallet too, like FROZEN (S-22.10 extended). No use case checks the Wallet's status for a hold, release or forfeit.**
- Who: you ("what can we even do?"). Claude: a closed Wallet can still hold money, which we'd owe at payout; the hold protects it the same way, and it moves only the Customer's own money. You: hold on CLOSED too.

**I-24.5 Code (Claude's build choices). Package `wallet.dispute`: `DisputeHold` (record, CHECK rules in Java, `place` / `release` / `forfeit`, `amountFor`); `DisputeHoldRepository` (insert, find, `resolve` guarded by `WHERE status = 'HELD'`); `HoldForDispute`; `ResolveDisputeHold` (one class for both outcomes: they differ only in the destination account); exceptions for mismatch, not found and conflict. `LockedLedgerAccounts.disputedOf` (shares a private lookup with `mainBalanceOf`). Contracts: a separate `DisputeHoldActivities` interface (`HoldForDispute`, `ReleaseDisputeHold`, `ForfeitDisputeHold`) on the `wallet` queue, with `HoldForDisputeRequest`, `DisputeHoldRequest` and `DisputeHoldResult(heldAmount, currency)`; four new `WalletActivityFailures`. `DisputeHoldActivitiesAdapter` maps them.**
- Why a separate interface, not more methods on `WalletActivities`: the top-up's callers and its three fakes in payment-service stay untouched.
- Resolve reads the hold unlocked to find the Wallet (immutable), locks the whole Wallet, then reads it again. Funding Clearing is locked only for a forfeit that moves money (the held amount is immutable, so the unlocked read decides).
- No outbox event yet: the notifications come with S-22.11's step.
- Constraint categories: dispute id length, currency, scale and positive disputed amount are Validation gaps (the activity parses and the domain checks first), the rest Invariant breaches. The ArchUnit rules now include `dispute` (the ledger, Limits and Activity know nothing of it; only it reads `dispute_hold`).

**I-24.6 Tests: `DisputeHoldTest` 10, `HoldForDisputeTest` 10, `ResolveDisputeHoldTest` 8, `DisputeHoldActivitiesAdapterTest` 3 (through Temporal: retries get the same answers and move money once; each failure type arrives non-retryable). Concurrency: two first holds at once → one row, one movement; a release and a forfeit at once → one wins, the other gets a conflict, the money moves once. Mutation-checked: with the row looked up before the Wallet lock, the concurrent-holds test fails on `pk_dispute_hold`, the backstop. wallet-service: 399 tests green; payment-service compiles against the new contracts.**

**I-24.7 The Dispute record in payment-service (S-22.6 and its amendments). V6 adds `dispute` (id text, opaque; `payment_intent_id`, `top_up_id`, amount and currency, `reason`, `evidence_due_by`, `shortfall`, `status`, `opened_at`, `closed_at`, `updated_at`). Package `payment.dispute`: `DisputeStatus` (the transition table, `isClosed`), `Dispute` (record with the CHECK rules in Java; `open`, `moveTo`, `held`, `hasHold`), `DisputeRepository` (`insertIfNew` by `ON CONFLICT DO NOTHING`, `find`, `move` guarded by `status = :from`, `recordShortfall` guarded by `shortfall IS NULL`).**
- Composite foreign key `(top_up_id, payment_intent_id, currency)` → `top_up`, through a new `uq_top_up_id_payment_intent_currency`, the same shape as wallet's `fk_dispute_hold_funding` (I-24.2): the database refuses a dispute naming one Top-up and another's PaymentIntent.
- `opened_at` is Stripe's `created`; `closed_at` is ours (the dispute object has no closing time), set by the first closed status and kept by a late win.
- `Dispute.open` refuses LOST (S-22.4 amended: a new record is OPEN until its forfeit has run). WON and DROPPED may be first: no money moves for them. `ck_dispute_inquiry_shortfall` keeps a shortfall off INQUIRY and DROPPED.
- `TopUpConstraints` became `PaymentConstraints`, moved to the service's root package: one registry per service, now holding two features' constraints. Categories: dispute id, reason, amount and currency are Validation gaps (Stripe's values, checked by the Dispute or the adapter first); the rest Invariant breaches; `pk_dispute` Expected.
- Gaps closed on the way (Claude): payment-service had no test that every schema constraint is registered (wallet and kyc have one); `PaymentConstraintsTest` adds it. Its ArchUnit test had only the shared rules; it now has wallet's own-table rules (only `topup` reads `top_up` and `payment_event`, only `dispute` reads `dispute`).
- CONTEXT.md: Dispute, Dispute status, Shortfall; Dispute → Top-up relationship.
- Tests: `DisputeStatusTest` 2, `DisputeTest` 11, `DisputeRepositoryTest` 8, `PaymentConstraintsTest` 2. Mutation-checked: without either guard (`status = :from`, `shortfall IS NULL`) its test fails (then restored). payment-service: 137 tests green.

**I-24.8 Dispute webhook routing (S-22.12, S-16.12). `dispute.api.DisputeWebhookController` (`POST /webhooks/stripe/disputes`, its own security chain and exception handler, same answers as the top-up endpoint) → `dispute.domain.DisputeEvents` (port; Stripe adapter `StripeDisputeEvents`) → `dispute.usecase.HandleDisputeEvent` → `dispute.domain.DisputeSaga` (Temporal adapter `TemporalDisputeSaga`: Signal-With-Start, workflow id = dispute id, default reuse policy). V7 adds `MISROUTED` and `UNKNOWN_STATUS` to `ck_payment_event_outcome`.**
- `stripe.StripeWebhooks`: what both adapters share (verify with a given secret, read the object, minor units to Money, the `pi_` an object names, which types belong to which endpoint). `flowpay.stripe.dispute-webhook-secret` (`STRIPE_DISPUTE_WEBHOOK_SECRET`).
- `dispute` reads `topup` (`TopUpRepository.findByPaymentIntent`, `PaymentEventLog`), never the reverse. The dispute port reuses `PaymentEvents`' signature exceptions: the same failure, answered the same way.
- `DisputeWorkflow` is only the contract for now (`run(Input)`, signal `DisputeChanged(News)`, task queue `payment`); the implementation is the next step. The news carries our status (mapped in the adapter) and the amount as a plain decimal (ADR-0004).
- The currency guard is unreachable while FlowPay holds only INR (a currency it doesn't hold has no amount, which is the tested path); kept for a second currency, and said so in its comment.
- What Claude found testing: without a workflow implementation, a second signal never shows in the history. The server buffers a signal that arrives while a workflow task is in flight and writes it when the task completes, and with no implementation every task fails. The test checks both events are SIGNALLED; the workflow's own tests will cover what it does with them.
- Tests: `DisputeWebhookAcceptanceTest` 8 (news reaches the workflow in our words, partial amount; closed signalled too; unknown `pi_`, unknown status, other currency alert with no workflow; payment event misrouted; `updated` ignored; the top-up secret refused), `StripeDisputeEventsTest` 14 (the ten statuses, four unknown ones), `StripeWebhookAcceptanceTest` +1 (a dispute event on the top-up endpoint is misrouted). Mutation-checked: without the adapter's misroute branch, its test fails (restored). payment-service: 160 tests green.

**I-24.9 The Dispute workflow (S-22.1 to S-22.7, S-22.13). `DisputeWorkflowImpl`: record (OPEN if first seen LOST; the opening alert once), wait for the Top-up to settle (final or REFUNDED; poll a minute doubling to an hour, alert after 10 checks), then loop: apply the most decided status heard, wait for a signal or fetch from Stripe (an hour doubling to a day). A run that finds the record already closed acts only on a late win; a record new and first seen WON or DROPPED still waits for the Top-up, to send its closing alert.**
- Claude's build choices: the signal handler keeps the most decided status (Inquiry < Open < Lost, Dropped < Won), so closed beats open whatever order they arrive in (S-22.4). Won or Lost reported on an Inquiry walks it through Open first (we missed the escalation): Lost then holds and forfeits; Won moves no money. Any move the status table refuses alerts and changes nothing (S-22.5). A fetch Stripe refuses, or a status we don't map, alerts and waits for the next one: the fetch is only the safety net. Alerts are logged from workflow code with the replay-safe logger, one `DisputeAlerts` class for the wording.
- Hold amount `min(disputed, Top-up amount)`, computed in the workflow with `Money` (pure); wallet-service caps it at the Main Balance (S-22.3 amended).
- payment-service side: `DisputeActivities` (`RecordDispute`, `GetDisputedTopUp`, `RecordDisputeHold`, `MoveDispute`, `FetchDispute`) → `AdvanceDispute` (use case; every write answers with the record as stored) and `DisputeProvider` (port; `StripeDisputeProvider`). A conflict on the record is non-retryable `DisputeConflict`; Stripe's refusal `DisputeFetchRejected`.
- Stripe error mapping moved into `StripeCalls`, shared by the gateway and the new provider (the gateway's behaviour unchanged). `ActivityStubs` made public, so both workflows share one retry policy.
- Found while writing the tests (Claude): the first version sent a new record first seen WON down the "closed record" path, so a DISPUTED Top-up won never got its "refund owed" alert. Fixed; `aDisputedTopUpWonAlertsThatARefundIsOwed` catches it.
- Tests: `DisputeWorkflowTest` 15 (test server, real adapter, fakes writing one ordered step list: hold, cap, win, loss, lost-first, won-first, in-flight Top-up, inquiry escalated by fetch, unknown fetched status, REFUNDED, DISPUTED won, refused hold retried, skipped, late win, contradiction), `DisputeOpsAcceptanceTest` 4, `StripeDisputeProviderTest` 3, `DisputePoliciesTest` 4; `DisputeWebhookAcceptanceTest`'s closed test is now end to end (hold, forfeit, LOST recorded with its shortfall). Mutation-checked: without the cap, and without the first-seen-WON fix, a test fails (restored). payment-service 182, platform 112 green.

**I-24.10 The Customer sees the hold (S-22.11 as amended). wallet-service: `disputedBalance` on `GET /v1/wallets/me` (`Ledger.disputedBalance`); Activity kind `DISPUTE_HOLD` with statuses `HELD`/`RELEASED`/`LOST` and a `fundingId` field; events `DisputeHoldPlaced`, `DisputeHoldReleased`, `DisputeHoldForfeited` (contracts, on the Wallet's topic, keyed by the Wallet, appended in the hold's or resolution's transaction, only when money moved, never on a retry). notification-service: three types, V3 extends `ck_notification_type`.**
- Claude's build choices: a hold's Activity item id is the Journal Entry that moved the money (the hold is keyed by Stripe's text id, Activity pages on UUIDs); this also leaves a ₹0 hold, with no entry, out by construction. `DisputeHoldActivity` (in `dispute`, like Funding's source) merges two keyset queries, held and released, each on its own partial index (V7). `ActivityItem` checks that the hold statuses and `fundingId` go with `DISPUTE_HOLD` only.
- Events carry the Funding id, held amount, the top-up's amount and opening time (the instant Activity shows), and no dispute id, reason or Shortfall. notification-service reads all three with one tolerant reader.
- Tests: `ActivityItemTest` +2, `ActivityAcceptanceTest` +2 (won: hold then release, the hold keeping its place; lost: one item, LOST; ₹0 not listed), `ActivitySourceContractTest` now covers the new source (holds sharing an instant with Fundings), `HoldForDisputeTest` +2, `ResolveDisputeHoldTest` +1 and a no-event check on ₹0, `GetMyWalletTest` 1, `WalletAcceptanceTest` checks a zero `disputedBalance`; notification `NewNotificationTest` +1 and every template, `NotificationEventListenerTest` +1 (the date in IST across midnight UTC). Mutation-checked: with the ₹0 guard on the placed event removed, a test fails (restored). wallet-service 407, notification-service 52 green.

## I-25. Ops endpoints in code (S-23; `m3/disputes`, 895b05f)

**I-25.1 `platform.authz.Ops`: the role name, the `/v1/ops` prefix, payment's code `PAYMENT_OPS_ONLY`, and `Ops.only(context, code)`, the one ops-only policy that `TopUpPolicies` and `DisputePolicies` now call. `"ops"` was defined twice before (`Authorizer`, `TopUpPolicies`); `DisputePolicies` reached into `TopUpPolicies` for it.**

**I-25.2 The edge gate is in `PlatformAutoConfiguration`'s filter chain: `requestMatchers(/v1/ops/**).hasRole(ops)`. Its access-denied handler, for an ops path, hands the MVC resolver `Authorizer.denyOpsPath(code)`, a `PolicyDeniedException` already audited, so the answer is built by the same handler as a policy's 403. The code comes from an `OpsGate` bean (`ObjectProvider`; absent → `ACCESS_DENIED`, now a constant in `PlatformProblems`). `OpsGate` checks its code's format at startup. payment-service declares it in `PaymentOps`. `Authorizer`'s Deny audit is one private method shared by `enforce` and the edge.**

**I-25.3 Paths: `/v1/ops/top-ups/{id}/manual-settlement`, `/v1/ops/top-ups/{id}/refund-retry`, `/v1/ops/disputes/{id}/money-step-retry`, `/v1/ops/disputes/{id}/money-step-skip`, built from `Ops.PATH_PREFIX`. The operator alerts (`RefundAttention`, `MoneyStepAttention`) and payment's CONTEXT.md name the new paths. No Bruno requests existed for them.**

**I-25.4 Tests: `PlatformStarterTest.OpsGate` 3, against a test endpoint under the prefix with no policy check at all: a customer gets 403 with the test app's own code and exactly one audit event (decision, action `OPS_PATH`, reason, Customer ID, read from the audit logger's events, not the console, whose pattern drops key-values); `ops` gets through; no token is still 401. payment's ops acceptance tests now go through both layers and still get `PAYMENT_OPS_ONLY`. Full build 1015 green.**

## I-26. Daily reconciliation in code (#55, branch `m3/reconciliation`, stacked on `m3/disputes`)

**I-26.1 Package `reconciliation` in payment-service: `domain` (plain Java: `Expected`, `StatementLineCheck`, `RecordCheck`, `FindingKind`, `Look`, `DayWindow`, `ProviderAmount`), `persistence` (`ReconciliationRepository`), `usecase` (`ReconcileDay`, `DeadMansSwitch`, `ReconciliationProperties`), `workflow` (the two workflows, activities, alerts, `ReconciliationSchedule`). The rules are pure functions, unit-tested without Spring or Temporal.**
- `Expected` turns S-24.2 into three exhaustive switches over `TopUpState` (charge, refund line, refund-failure line), each answering NONE, MAY_ARRIVE (in flight on the first look) or YES. A new Top-up state doesn't compile until it says what Stripe should show.

**I-26.2 Ports, ADR-0005: `ProviderStatement` (Stripe's side) is implemented by `stripe.StripeStatement`; `TopUpRecords` and `DisputeRecords` (our side) are implemented by their owners, `topup.persistence.TopUpReconciliationRecords` and `dispute.persistence.DisputeReconciliationRecords`, delegating to two new keyset reads (`findCreatedBetween`, `findOpenedBetween`). The same shape as `WindowTotals` (I-15.9). ArchitectureTest: only `reconciliation` touches its `reconciliation_*` tables.**

**I-26.3 The statement is Stripe's balance transactions for `[IST midnight, next IST midnight)`, 100 per page, with `expand[]=data.source`, so each refund or dispute line carries its object's PaymentIntent and its own amount and currency (S-24.5) in the same call. A line's kind is its `reporting_category` (`charge`, `refund`, `refund_failure`, `dispute`, `dispute_reversal`); the rest (payouts, fees) are skipped. The cursor is the page's last transaction, skipped or not. A category whose source has an unexpected type is a non-retryable refusal.**

**I-26.4 Us → Stripe (S-24.4's build choice): one Stripe retrieve per record, by its own id. A Top-up whose state says it was charged → its PaymentIntent (`status`, `amount_received`); one with a refund id → the refund; each Dispute opened that day → the dispute. A 404 (`resource_missing`) means "Stripe has no such object", not an error.**
- Rejected: fetching Stripe's lines for a wider window and matching in memory. Cheaper in calls, but the margin is a guess (a refund can come days after the charge), and it needs a second way to match. At our volume, two calls per Top-up are nothing; records go 25 per page so a page stays under its 5-minute attempt.

**I-26.5 Clearing without carrying keys: each run has an id (`reconciliation_run`), every finding it sees gets `last_run_id = run`, and `finish` clears the day's OPEN findings with another run id, then finishes the run, in one transaction. The workflow carries only counts and the fee totals, never the set of keys it found.**
- The upsert (`ON CONFLICT (day, reference, kind) DO UPDATE`) refreshes the detail, `in_flight` and `last_run_id`; a CLEARED row becomes OPEN again with `cleared_at` null; a RESOLVED row keeps its status. A finding from both directions with the same key (e.g. `AMOUNT_DIFFERS` on `pi_…`) is one row.
- RESOLVED is written by hand, as for `ledger_discrepancy` (S-11.11): no endpoint, and `payment_app` has no grant on `resolved_at` and `resolution`. The test writes it as the schema owner.

**I-26.6 Workflows: a Schedule (`reconciliation-nightly`, cron `0 2 * * *` in `Asia/Kolkata`, overlap SKIP, 1-day catch-up) starts `NightlyReconciliationWorkflow(zone)`. It works out today from `Workflow.currentTimeMillis()` in that zone and runs two children side by side: `reconciliation-<yesterday>` on its FIRST look and `reconciliation-<day before>` on its SECOND. The child id is the day's, so two runs of a day can't overlap. A child that fails has alerted by itself; the nightly run still completes.**
- The zone is a workflow argument: workflow code can't read Spring configuration.
- A catch-up run that starts late still counts days from when it runs, not when it was scheduled. Acceptable: the two looks overlap by a day.

**I-26.7 Bounded retries, unlike the money workflows: each activity retries from 1 s, doubling to 5 min, for up to 2 hours (schedule-to-close), and an attempt may take 5 minutes. After that the day's run alerts and fails, unfinished, having cleared nothing. A failed first look is rerun by the next night's second look; a failed second look says in its alert that the day needs a manual run. A request Stripe refuses outright (a bad key) is non-retryable and fails at once.**

**I-26.8 `ReconciliationSchedule` (an `ApplicationRunner`) registers the Schedule at startup, or updates it to the current configuration if it exists. A registration failure is alerted and doesn't stop the service. `flowpay.reconciliation.schedule-enabled` is false in tests: the in-process test server has no Schedules.**

**I-26.9 The dead man's switch is a Micrometer gauge, `flowpay.reconciliation.days.since.finished`: days between today (IST) and the newest finished run's day, NaN before the first one. It is exported over OTLP like the other metrics. Not built: the Grafana alert rule (above 2) is not provisioned; there are no Grafana alert rules in `infra/` yet.**

**I-26.10 Alerts (`Alerts.ALERT` log lines): a finished run with mismatches lists the first 20 (the rest are in the table); one with only in-flight findings logs at info; a run that gave up says which look failed and what happens next.**

**I-26.11 Docs: payment's CONTEXT.md gains Reconciliation and Finding (and the relationship through ports); `docs/schema.md` gains the M3 Reconciliation section, 14 constraint rows and the grants. V8 is a new migration; nothing earlier was edited. Two indexes added for the keyset reads: `ix_top_up_created_at`, `ix_dispute_opened_at`.**

**I-26.12 Tests: `StatementLineCheckTest` 15, `RecordCheckTest` 12, `DayWindowTest` 2, `StripeStatementTest` 4 (the real SDK against WireMock: expanded sources, skipped payout, cursor, 404 → empty), `ReconciliationRepositoryTest` 4, `DeadMansSwitchTest` 1, `NightlyReconciliationWorkflowTest` 2, `ReconciliationScheduleTest` 1, `ReconciliationAcceptanceTest` 5 (the workflow on the test server with the real activities and database, Stripe faked one line per page). The two ACs are `reportsAMismatchInEachDirection` and `reRunningADayProducesTheSameReport`. Full build 1062 green.**

## I-27. Card top-ups end to end in code (#56, branch `m3/e2e`, stacked on `m3/reconciliation`)

**~~I-27.1 S-25.8 settled from Stripe's docs before building: test card 4242 / `pm_card_visa` is "unenrolled": "Even if your Radar rules request 3D Secure, the customer won't be prompted to authenticate." So `request_three_d_secure=any` stays, Bruno confirms headless with `pm_card_visa`, and the challenge card `4000 0000 0000 3220` (`pm_card_threeDSecure2Required`) is for the page by hand.~~**
- **Wrong (2026-11-25, first Bruno run):** that quote is about Radar rules; `any` on the PaymentIntent challenged `pm_card_visa` anyway. Claude settled an open question from a doc line that didn't cover it. Fixed by S-26.1 / I-28.1. The challenge card and the page by hand stay.
- Not verified: confirming with the publishable key and a `pm_card_*` id. Stripe documents that call only with the secret key; the first Bruno run against test mode tells.

**I-27.2 Payment window (S-25.5): `PaymentWindow` (record, `DEFAULT` 5 min, `FLOOR` 10 s, `checked(value, shortAllowed)`) built once by `PaymentWindowConfiguration` from `flowpay.top-ups.payment-window`, logged at startup; `TemporalTopUpSaga` puts it in `TopUpWorkflow.Input.paymentWindow`; `PaymentSettlement.settle(id, window)` waits it; `Input.paymentWindowOrDefault()` gives a null (older workflow) 5 minutes. Profiles: default 5m, `local` `${TOP_UP_PAYMENT_WINDOW:1m}`, `e2e` 15s.**
- Tests: `PaymentWindowConfigurationTest` (default, short allowed in local/e2e, refused under 5m elsewhere, refused under the floor even locally, longer allowed); `TopUpWorkflowTest.theConfiguredWindowIsTheOneTheWorkflowWaits` (30 s cancels before 5 min); the recorded histories, which have no window, still replay.
- Section 0, row 0.36: the name and the local value.

**I-27.3 Local limits as data (S-25.7): `services/wallet-service/db/local/afterMigrate.sql`, a Flyway afterMigrate callback (runs after every migrate, so it wins over later V-migrations), sets REGULAR to Transfer Maximum ₹5,000, Outflow ₹10,000, Inflow ₹20,000, Balance Cap ₹10,000, Funding Maximum ₹5,000, Funding Limit ₹10,000 (every CHECK's order holds). compose's `migrate-wallet` adds the location; the deploy (and the tests' `ServicePostgres`) never do.**
- Why these: C fills in two top-ups; A's Insufficient-Balance check stays reachable (balance well under the Transfer Maximum); the Top-ups folder (₹200 a run) reruns ~50 times a day.

**I-27.4 The guard (row 0.34): `limit.persistence.LocalLimitsGuard` (`InitializingBean`) reads `obj_description('limit_tier'::regclass)`; marked and outside `local | e2e` → `IllegalStateException`, the service doesn't start; marked inside → a WARN. Rule unit-tested; the SQL runs against the real database in every wallet acceptance test (unmarked) and in the e2e stack (marked).**

**I-27.5 Tracing through Temporal (S-25.1): no hand-written interceptor. The Temporal Spring starter's `OpenTracingAutoConfiguration` builds an `io.opentracing.Tracer` from our OpenTelemetry through `OpenTracingShim` when `temporal-opentracing` and `opentelemetry-opentracing-shim` are on the classpath, and its client and worker templates then install `OpenTracingClientInterceptor` / `OpenTracingWorkerInterceptor`. Both dependencies added to payment- and wallet-service (catalog; the shim's version is Boot's).**
- Spans seen in `TopUpTraceTest`: `UpdateWithStartWorkflow:TopUp`, `StartActivity:`/`RunActivity:` for OpenFunding, CreatePaymentIntent, AwaitTopUpPayment, FundWallet, `HandleUpdate:AwaitStart`, all in the POST's trace.
- Finding: `RunWorkflow:TopUp` ends only when the workflow returns, so it isn't exported while a top-up is in flight (and is lost if the worker restarts before then): S-25.1's long-span concern, inside Temporal's own interceptor. Activity spans are short and carry the trace; accepted, documented in the test.

**I-27.6 `platform.tracing.TraceContexts` (bean in `TracingAutoConfiguration`): `currentTraceparent()` (moved from the outbox's private `inject`; `Outbox` now takes `traceContexts::currentTraceparent`) and `linkCurrentSpanTo(traceparent)` (parses W3C `00-…`, `Span.current().addLink(...)`; an unreadable value is logged and skipped, never fails the request).**

**I-27.7 The webhook link (S-25.2, S-25.3): V9 `top_up_trace(top_up_id PK/FK, traceparent CHECK W3C)`, `SELECT, INSERT` for payment_app, three constraints registered in `PaymentConstraints` and `docs/schema.md`. `topup.usecase.TopUpTracing`: `started(id)` (StartTopUp, right after a new row's insert, still in the POST's span: tag `flowpay.top_up.id`, save the traceparent) and `provider(id)` (HandlePaymentEvent, for every event routed to a Top-up: tag, link). `TopUpTraceTest` proves the link and that FundWallet stays in the top-up's trace.**

**I-27.8 CI end to end (S-25.4): module `:e2e` (java-conventions; JUnit, AssertJ, Awaitility, Jackson), task `e2eTest` (default `test` disabled, so `build` never runs it; depends on the four `bootJar`s). `Stack` (JUnit extension) runs `docker compose -p flowpay-e2e --env-file infra/.env.example -f infra/compose.yaml -f e2e/compose.e2e.yaml up -d --build <four services> stripe`, waits for each `/actuator/health` UP, and `down -v` at the end (`-Pe2eKeep=true` keeps it). The overlay adds the services (profiles `docker,e2e`; kyc gets the local development keys by env) and `wiremock/wiremock:3.13.1` as `stripe`, with `FLOWPAY_STRIPE_API_BASE=http://stripe:8080`.**
- Customers: `Customers` creates a public password-grant client `flowpay-e2e` in the throwaway Keycloak through its admin API (never in the realm file), registers a user (default role → `customer`), submits KYC, waits for the Wallet to be OPEN (kyc-service → Debezium → Kafka → wallet-service).
- Stubs (row 0.35): create (matches `Idempotency-Key` and `request_three_d_secure=any`; id `pi_<top-up id without dashes>` by response templating), retrieve, cancel. The SDK sends form brackets unencoded, which the first run caught.
- Tests (`TopUpEndToEndTest`): paid once (and the same event again moves nothing), decline-then-retry (nothing changes, one PaymentIntent, one credit), unpaid → CANCELLED after the 15 s window (one cancel at Stripe). Green locally against a cold stack.
- CI: a second job, `e2e`, runs `:e2e:e2eTest -Pe2eKeep=true`, and on failure saves the containers' logs and the reports.
- Not in the e2e stack: Grafana/Tempo (only the services' dependencies are started), so the trace is proved by `TopUpTraceTest` in CI and by Bruno live.

**I-27.9 Bruno: folder order Onboarding → **Top-ups** (new, seq 2) → Money (seq 3) → **3-D Secure check (by hand)** (seq 4, not for the Runner). Top-ups: 1. A pays, 2. declined then retried (`pm_card_visa_chargeDeclined`, then `pm_card_visa` on the same PaymentIntent), 3. left to time out, 4. prove the trace (Tempo by `flowpay.top_up.id`: the trace with wallet-service's spans, and the other one's link to it). Confirmation is the browser's call, `POST /v1/payment_intents/{id}/confirm` with `stripePublishableKey` (a secret environment variable) and the `client_secret`; waits poll with the OAuth2 credential (`bru.getOauth2CredentialVar`).**
- Money: C is filled by real top-ups in one scripted request (up to the Funding Maximum each, until less than ₹100 of room), then a ₹100 top-up to full C is refused `WALLET_BALANCE_CAP_EXCEEDED`. Folder 4 reads A's own Transfer Maximum instead of ₹50,000.
- Not run by Claude: Bruno against Stripe test mode needs your keys.
- Docs: `services/payment-service/docs/stripe-local.md` (keys, two filtered `stripe listen` processes, one per endpoint, since each endpoint alerts on the other's events; run; Bruno; 3-D Secure steps) and `docs/3ds-check.html` (Stripe's Payment Element, `confirmPayment` with `redirect: "if_required"`; served from localhost).

## I-28. 3-D Secure `automatic` in code (S-26.1, on `m3/e2e`)

**I-28.1 `StripePaymentGateway.createPaymentIntent` sends `payment_method_options[card][request_three_d_secure]=automatic` (`RequestThreeDSecure.AUTOMATIC`) instead of omitting the option: Stripe's default either way, but sent, it is visible in the code and asserted by `StripePaymentGatewayTest` (renamed `createsACardOnlyPaymentIntentWithAutomatic3dsKeyedByTheTopUp`) and the e2e WireMock stub `create-payment-intent.json`. Javadoc on the class and on `PaymentGateway.createPaymentIntent` reworded; `stripe-local.md` and Bruno's Top-ups folder docs say why.**
- Who: Claude (sent explicitly rather than omitted).

## I-29. Webhook link on the root span in code (S-27.1, on `m3/e2e`)

**I-29.1 New package-private `platform.tracing.RootSpans`: walks the current Micrometer Observation up its parents to the first one and takes that Observation's span (`TracingObservationHandler.TracingContext`); without an Observation (a Temporal activity), the current span. `SpanAttributes.putOnRoot(key, value)` added; `TraceContexts.linkCurrentSpanTo` renamed `linkRootSpanTo`. `TopUpTracing.provider` uses both. `TopUpTraceTest` now also asserts the linked span has no parent and is named `http post /webhooks/stripe`. Bruno folder 4's docs say where to find the link.**
- Found while building: `OtelSpan.toOtel(span)` can return the bridge's `SpanFromSpanContext` wrapper, which doesn't override `addLink`, so the call fell through to the OpenTelemetry API's no-op default and the test failed with no links. The wrapper's `storeInContext` stores the SDK span itself, so `Span.fromContext(toOtel(root).storeInContext(Context.root()))` unwraps it through public API only.
- `libs/platform` now declares `io.micrometer:micrometer-tracing-bridge-otel` (`implementation`, Boot's BOM version); the starter brought it at runtime only.
- Who: Claude.

## I-30. M3's first CI run (PRs #57–#64)

**I-30.1 Test code saves instants through `Timestamps.now`, as main code does.** 71 tests failed only on CI's Linux JVM, whose clock has nanoseconds; `Timestamps.toColumn` refuses them (Postgres would round silently). macOS's clock stops at microseconds, so every local run passed. Sources: `TestFundings` (66), four `cancel(Instant.now())` (#50), one in `StripeWebhookAcceptanceTest` (#53), `DeadMansSwitchTest` (#55). Each fixed on the branch that introduced it, merged forward (no rebase or force-push); verified with `./gradlew build` in an `eclipse-temurin:25` container, 1073 tests green. Main code was already right.
- Lesson: a local green on macOS doesn't cover clock precision. Reproduce CI-only failures in a Linux container with `--continue` (Gradle stops at the first failing task, so CI shows only part of the list).
- Who: Claude (Auto-fix).

**I-30.2 Postgres's compose healthcheck is `pg_isready -h 127.0.0.1`, over TCP.** On a fresh volume the image runs the init scripts on a temporary server that listens on the socket only, then restarts; the socket check passed in that window, and in CI `temporal-schema` was refused and the e2e stack never came up (the first e2e run had won the race). Checked on a fresh volume: the TCP check fails during the temporary server and passes after the restart. On `m3/e2e` (33f56b7); the local stack gets it too.
- Who: Claude (Auto-fix).

## I-31. Dispute events in code (#65, branch `m4/dispute-events`)

**I-31.1 One event per status, not per move: `DisputeStatusEvents.reached(dispute)` maps OPEN → `DisputeOpened`, WON → `DisputeWon`, LOST → `DisputeLost`, INQUIRY and DROPPED → none.** `AdvanceDispute` calls it after the write that really changed the status: `record` when `insertIfNew` returned true, `move` when the guarded `UPDATE … WHERE status = from` returned true (the boolean was ignored before). Every path follows: INQUIRY → OPEN (including the workflow's silent escalation before a WON/LOST) is Opened; a first-seen LOST is stored OPEN, so Opened then Lost after the forfeit; the late win is a second Won.
- Why: a retried activity or the loser of a race finds the status already there and publishes nothing, so there's exactly one event per real transition without an inbox on the producer side.
- Name: `DisputeStatusEvents`, since `DisputeEvents` is the inbound webhook port (S-29.8). In `dispute/usecase`, package-private, like wallet's `DisputeHoldEvents`; aggregate type `dispute`, so topic `flowpay.payment.dispute`.
- Who: Claude.

**I-31.2 `@Transactional` on `AdvanceDispute.record` and `move`.** No transaction existed on the dispute path: each repository call autocommitted, and `Outbox.append` refuses to run outside one. `held` stays as it was (it writes a shortfall, never a status).
- Who: Claude.

**I-31.3 payment-service's outbox: `V10__outbox.sql` is wallet's V1 + V2 in one (rows kept, `spec_version` column, heartbeat table), publication `payment_outbox` over both tables; `flowpay.outbox.replication-slot`/`retention: 7d`; `infra/debezium/payment.json` (wallet's with payment values); the init script creates `payment_debezium`; compose passes `PAYMENT_DEBEZIUM_PASSWORD` to Postgres and Connect and makes `connector-init` wait for `migrate-payment`; topics `flowpay.payment.dispute` and `__debezium-heartbeat.flowpay.payment`.** No DLT topic: nothing consumes it yet (#67/#68 add it). `PaymentConstraints` registers the three outbox constraints as invariant breaches (the schema test caught them).
- Cost: an existing local Postgres volume has no `payment_debezium` role (the init script runs once), and a local `infra/.env` needs `PAYMENT_DEBEZIUM_PASSWORD`; `docker compose down -v` and copying the line from `.env.example`.
- Who: Claude.

**I-31.4 Tests: `AdvanceDisputeEventsTest` (10, real Postgres: every path's outbox rows, payload shape, key) and payment's own `OutboxRelayTest` (the connector from `payment.json` delivers to `flowpay.payment.dispute` with key = Top-up id and every `ce_*` header; slot lag gauge).** The relay's platform behaviour (snapshot, rollback, heartbeat) stays tested once, in kyc. Full build green except one run where `apache/kafka-native` segfaulted on start under the parallel build; payment-service's suite then passed whole (249).
- Who: Claude.

## I-32. Admin role and reporting-service skeleton (#66, branch `m4/reporting-skeleton`)

**I-32.1 The staff roles are one list: `StaffRole { OPS, ADMIN }` in `platform.authz`, each with its role and path prefix; `StaffGate(role, deniedCode)` replaces `OpsGate`.** The filter chain walks `StaffRole.values()`, one `hasRole` rule per prefix, and answers a refusal with the service's gate for that role (`PAYMENT_OPS_ONLY`, `REPORTING_ADMIN_ONLY`) or the generic `ACCESS_DENIED`; two gates for one role fail startup. Policies use `StaffRole.X.only(context, code)`. `Ops` and the new `Admin` keep only constants, because mapping annotations need compile-time constants and enum fields aren't. The edge audit's action is `<ROLE>_PATH` (`OPS_PATH` unchanged).
- Why: a second copy of `Ops`/`OpsGate`/the matcher for admin would be a copied shape; with the list, a third staff role is one enum constant and every service gates it.
- Rejected: an `AdminGate` beside `OpsGate`; an admin rule only in reporting's own config (S-29.14 wants it in every service).
- Who: Claude.

**I-32.2 Every Permit to a staff principal is audited, `admin` included, not just `ops`'s.** Message "Authorization permitted for staff". ADR-0010 amended.
- Why: what staff looked at is worth a record as much as what they did; reads are rare, so the volume is nothing.
- Who: Claude.

**I-32.3 The skeleton: port 8085; `V1__inbox.sql` (platform inbox, grants to `reporting_app`); `ReportingConstraints` with `pk_inbox` Expected and its schema test; `ReportingAdmin` declares the admin gate; no `@KafkaListener` yet (each projection issue adds its own, consumer group `reporting-service.<projection>`); inbox retention 14d like notification.** No `reporting_debezium` role: no outbox (the init script gets three arguments). `ServicePostgres` knows `reporting`.
- Who: Claude.

**I-32.4 Dev admin `admin@flowpay.local` / `admin`, inline in the realm export like the customer and ops users (not from `.env`).** Realm role `admin` added beside `ops`.
- Cost: an existing local Keycloak keeps its old realm until `up -d --force-recreate keycloak`; an existing Postgres volume has no `reporting` database until `down -v`.
- Who: Claude (said "from `.env`" when proposing; the existing users are inline, so followed them).

**I-32.5 Tests: platform `StaffRoleTest` (8), `PlatformStarterTest$AdminGate` (4: customer refused with the default code and audited `ADMIN_PATH`, ops refused, admin through, no token 401) and an admin row in `OpsGate` and `DisputePoliciesTest`; reporting's `AdminGateTest` on stand-in endpoints from a `@TestConfiguration` (admin through, Customer and ops 403 `REPORTING_ADMIN_ONLY`, no token 401, admin 403 on `/v1/ops`); payment's `DisputeOpsAcceptanceTest.anAdminMayNotDecide` against the real ops endpoint.**
- Who: Claude.

## I-33. Pay-in and Transfer facts (#67, branch `m4/flow-facts`, stacked on `m4/reporting-skeleton`)

**I-33.1 `V2__flow_facts.sql`: `funding_fact` and `transfer_fact`, each `event_id uuid` PK, `slot timestamptz`, `amount numeric`, `currency text`; `ck_*_slot` (`date_bin('15 minutes', slot, '2000-01-01Z') = slot`) and `ck_*_amount` (`> 0`) as Invariant breaches; grants SELECT, INSERT only (insert-only facts).**
- Why: the checks are a second guard behind `Slot` and the payload's pattern; an Invariant breach makes the platform send the event to the DLT rather than retry. No index on `slot` yet: #69 adds what its query needs.

**I-33.2 Code: package `reporting.flow` — `domain` (`Flow { FUNDING, TRANSFER }`, `Slot` with `of(ce_time)` and `day()` in `Asia/Kolkata`, `FlowFact`), `persistence` (`FlowFactRepository.insert`, `ON CONFLICT ON CONSTRAINT pk_*_fact DO NOTHING`, a switch on the flow picks the table), `usecase` (`RecordFlowFact`, logs event id and flow only), `api` (`FundingFactListener`, `TransferFactListener`, shared `Facts.of`, local `ConsumedPayloads` with only amount and currency).**
- Currency stays text with an ISO pattern, not `libs:money`'s `Currency` enum: a tolerant reader, so a currency wallet adds later is recorded, not dead-lettered. The amount pattern refuses zero (a lookahead), so a zero amount is a poison event.
- Rejected: one generic repository over a table parameter (the jOOQ tables have distinct field types; a two-case switch is plainer).

**I-33.3 Tests: `SlotTest` (9: bucket edges, 23:59:30 IST is on its day, midnight starts the next, a slot never straddles midnight in Kolkata, Kathmandu, St John's or UTC, unaligned starts refused); `FlowFactListenerTest` (8, real Kafka and Postgres: a pay-in recorded with its slot, a redelivery adds no row, 23:59 IST lands on yesterday via the SQL the summary will use, a Transfer with a note leaves no ID, Handle or note in any table (every row as JSON) or the logs, FundingDeclined and WalletProvisioned skipped and not dead-lettered, TransferDeclined skipped, no `ce_time` and a zero amount dead-lettered).** Reporting: 32 tests.

**I-34.1 Branch `m4/stocks`, cut from `m4/flow-facts` with `m4/dispute-events` (#65) merged in: #68 needs both #65's contracts and #66/#67's consumer code. The merge's conflicts (init script, compose, infra README) were resolved there, keeping both sides: payment gets its Debezium role, reporting gets none.**
- Who: Claude (tooling).

**I-34.2 `V3__stocks.sql`: `wallet (event_id uuid, pk_wallet)`; `dispute (dispute_id text, status smallint, amount numeric, currency text)` with `pk_dispute`, `ck_dispute_id` (1–255), `ck_dispute_status` (1, 2, 3), `ck_dispute_amount` (> 0). Grants: SELECT, INSERT on both, UPDATE (status) on `dispute`. PKs Expected, checks Invariant breaches.**

**I-34.3 Code: package `reporting.stock` — `domain` (`DisputeStatus` with a Lombok-held `rank` and `ofRank`, `DisputeStock`), `persistence` (`WalletRepository.insert`, `DisputeRepository.moveForward`), `usecase` (`RecordWallet`, `RecordDisputeStatus`, logging the event id and status only), `api` (`WalletListener`, `DisputeListener` with one route per type onto a shared `DisputeChanged` payload, an empty `WalletProvisioned` payload). The amount and currency formats and `V1` moved into a shared `reporting.ConsumedFormats`.**

**I-34.4 Tests: `DisputeStatusTest` (8: the stored ranks, their order, rank round-trip, unknown ranks refused); `StockListenerTest` (12, real Kafka and Postgres: a Wallet counted, a redelivery counted once, no Wallet id, Customer ID or Handle in any table or the logs, other Wallet events count nothing and aren't dead-lettered; a dispute opened with its amount, opened then won, WON before OPEN stays WON, LOST then WON is one WON row, WON then LOST stays WON, many events are one row, a zero amount and a blank id dead-lettered). Test helpers `Events` (moved up a package, dispute events added) and `Rows` shared with #67's tests. Mutation: removing the upsert's `WHERE` fails 2 tests. Reporting: 52 tests.**

## I-35. Admin summary endpoint (#69, branch `m4/summary`, stacked on `m4/stocks`)

**I-35.1 Each read sits in the repository that owns its table: `FlowFactRepository.totalsPerDay(flow, from, until)` (`(slot AT TIME ZONE 'Asia/Kolkata')::date`, `GROUP BY day, currency`), `WalletRepository.count()`, `DisputeRepository.totalsPerStatus()` (`GROUP BY status, currency`). All return `reporting.CurrencyTotal(currency, sum, count)`, which sits in the root package because both `flow` and `stock` return it.**
- Rejected: a `summary.persistence` reading the other packages' tables itself (two packages writing and reading one table's shape); `CurrencyTotal` in `summary.domain` (would make `flow` and `stock` depend on their reader).
- Who: Claude.

**I-35.2 Package `reporting.summary`: `domain` (`SummaryRange` with `endingAt(now, days)`, `dates()`, `from()`, `until()`; `DaySummary`; `Summary`), `usecase` (`ReadSummary`, transactional per S-29.28; the service's `Clock` bean, UTC), `api` (`SummaryController` at `Admin.PATH_PREFIX + "/summary"` with `@Min(1) @Max(31)`; `SummaryResponse` with `Day`, `Now`, `Disputes`, `Total`). No use-case policy: the admin edge gate is the only guard, as for `ops`.** *(Wrong about `ops`, which has both; corrected by S-36.1: the use case enforces `VIEW_SUMMARY`.)*
- Who: Claude.

**I-35.3 Tests: `SummaryApiTest` (16, real Postgres, rows put straight into the projections: 7 days by default, oldest first, only today partial; `days=1`; `days=31`; a quiet day's empty lists; sums per India day and currency across 23:45/00:00 IST; facts before the range and after today left out; disputes per status and currency; the Wallet count; no ids in the body; 0, 32, −1 → 422 `VALIDATION_FAILED`; `seven`, `1.5` → 400; empty `days=` → 7; a Customer → 403 `REPORTING_ADMIN_ONLY`). A `TestClock` replaces the clock in every `ServiceTest`, so the context stays shared. Isolation from other tests' rows: each test stops the clock on its own day in 2031 and gives its disputes a currency only it uses; the Wallet count is checked as a difference. Not tested: the snapshot itself (it needs two transactions racing). Reporting: 68 tests.**
- Who: Claude.

**I-35.4 Bruno: an `admin` folder with its own OAuth2 token (`credentials_id: admin`, `admin@flowpay.local`): Summary (shape only, never numbers, so it reruns) and Too many days (422). `reportingUrl` added to the local environment. The Customer-refused request is left to #70's end-to-end folder.**

## I-36. Admin reporting end to end (#70, branch `m4/e2e`, stacked on `m4/summary`)

**I-36.1 The e2e stack gains `reporting-service` (port 8085, after `migrate-reporting`). The test helpers are split by job:**
- `Keycloak`: users and tokens, moved out of `Customers`.
- `Staff`: the realm's `admin` and `ops` users.
- `TopUps`: start, pay, await, and the Funding, moved out of `TopUpEndToEndTest`. `funded(customer, amount)` does all of it.
- `Wallets`: balance, Handle, `send` and `attempt`.
- `Disputes` with `StripeFake.disputeEvent` / `deliverDispute`: signed with the dispute endpoint's own secret.
- `AdminSummary`: `Snapshot`, `Total` with trailing zeros stripped, `quiet`, and growth per S-29.30.
- `ReportingProjections`: stop/start, inbox count, delete the inbox, truncate, and delete the `reporting-service.*` consumer groups through Kafka's `Admin` client.
- `Stack` now returns compose's output, for `psql`.

**I-36.2 Tests:**
- `ReportingEndToEndTest` (5): pay-in and Transfer once each, plus 2 Wallets, with a resent webhook and a Declined Transfer adding nothing; won; lost; late win; only admin reads it.
- `ReportingRebuildTest` (2, last): S-29.33.
- `junit-platform.properties` orders the classes.
- Top-ups have a ₹100 minimum, so every test amount is at least that.
- 10 e2e tests in about 3.5 minutes, green on two fresh stacks.
- `-Pe2eKeep=true` can't be rerun on a kept stack (`temporal-schema` fails a second time). That predates #70, so tear the stack down first.

**I-36.3 Bruno `admin` has four subfolders:**
1. Reads: summary, 32, 0, `seven`, 31.
2. Who is refused: per-request OAuth2 for A (`credentials`) and ops (`ops`), and no auth at all.
3. Money reaches the summary: B's Handle, A's ₹100 top-up, ₹50 to B, then the summary after.
4. A dispute reaches the counts: S-29.31.

The growth arithmetic lives once in `bruno/lib/summary.js` (in paise, as integers), loaded with `require`. The secret `stripeSecretKey` is added to the local environment.

Verification so far:
- `summary.js` was run in Node against the e2e stack's real summary, including a crafted midnight pair.
- Each read's expected status was checked with curl.
- Folders 3 and 4 have not been run in the Bruno app: they need a browser sign-in and Stripe test mode.
- Who: Claude (tooling).

**I-36.4 Postgres `max_connections=200` (the default was 100) in `infra/compose.yaml`, 06def43; the e2e stack inherits it. Bruno's Find the dispute no longer checks the `dp_` prefix: test mode issued `du_…` ids (c83ba30).**
- Found by: with all five services under `bootRun`, notification and reporting reported DOWN while their liveness and readiness were UP. Non-superuser logins were refused ("remaining connection slots are reserved").
- Why: Temporal opens 64 connections at start. Each service's Hikari pool wants 10, and each outbox connector takes 3. That is about 120 with every service up.
- Why it showed only now: a pool short of its 10 still works, and is DOWN only with none. Before M4 about 7 slots were left over, which kyc and notification shared. M4 added `payment_debezium` (3) and a fifth pool, so the last services to start got none. kyc too had only 4 of its 10. The e2e stack has the same exposure, depending on which service starts first.
- Cost: about 1 MB per idle backend (225 MB at 98 connections), so 200 stays well under the container's 512 MB.
- Rejected: capping Temporal's pools or shrinking every Hikari pool. Each means tuning things that work, just to save memory a laptop doesn't miss.
- Also on the user's old local volume: the init script runs only on an empty volume, so `payment_debezium` and the `reporting` database were created by hand with the script's own SQL. The data was kept, and `infra/.env` gained the two reporting passwords from `.env.example`.
- Who: Claude (tooling); the user approved the restart.
- Aftermath: reporting's first start fell in the outage. Its 13 old events (9 FundingCompleted, 3 WalletProvisioned, 1 TransferCompleted) failed with `53300`, used up their 5 retries (~15 s) and went to the DLTs, and the offsets moved on. Recovered by the replay in schema.md: reporting stopped, its four groups reset to earliest (the inbox was already empty), then restarted. After that its rows matched wallet-service's exactly. The dead letters were left on the DLTs. Open question for the user: should a database outage (a transient failure, not a poison event) keep retrying until the database is back, instead of dead-lettering? There is still no DLT redrive tool. Opened as #71 (`needs-triage`, no milestone).

## I-37. Reporting walkthrough batch (S-31 to S-34, branch `m4/reporting-walkthrough`, stacked on `m4/e2e`)

**Built 2026-11-29, committed as 051950e, pushed 2026-12-04.** Every reporting item of S-31 to S-34 except the ones outside the service (S-31.6's other three registries, S-32.5's other listeners, S-32.7 in wallet and payment).

**I-37.1 Migrations rewritten in place (S-32.8):**
- V2 is `flow_fact` with the flow code, the slot check, the amount check, the INR check (`ck_flow_fact_currency`) and the scale check (`ck_flow_fact_scale`, wallet's `CASE currency WHEN 'INR' …` form), plus `ix_flow_fact_flow_slot` and the grants.
- V3 is `wallet(wallet_id)`, and `dispute` gains `ck_dispute_currency` and `ck_dispute_scale`.
- V4 is deleted. `ReportingConstraints` lists 14 constraints, and `ReportingConstraintsTest` checks them against the schema.

**I-37.2 Code:**
- `reporting.shared`: `CurrencyTotal` (now checks `sum > 0`), `ConsumedFormats` (no `V1`; `^INR$` and at most 2 decimals), `Days.ZONE` and `ClockConfiguration`.
- `reporting.persistence`: `ReportingConstraints` only.
- Payloads: `FundingCompletedPayload`, `TransferCompletedPayload` (both implementing a top-level `MovedMoney`), `WalletProvisionedPayload(walletId)` and `DisputeChangedPayload`, each with `VERSION = 1`. Stock maps through `Disputes.of(status, event)`.
- The listeners take `TYPE` and `TOPIC` from the contract records. **`TOPIC` was added to all 13 contract records** in libs/contracts, with only reporting's listeners using it so far. The other services' listeners still use strings (S-32.5's rest).
- `DisputeStock` became `Dispute`. `Slot.day()` and `Slot.DAY_ZONE` are gone. `DisputeStatus.ofRank()` became `DisputeRepository.statusOf()`.
- `ReadFlowTotals.perDay` and `ReadStockTotals.wallets()/disputes()` open no transaction of their own, so `ReadSummary`'s REPEATABLE READ covers them. `SummaryRange.isPartial(day)`. `Summary` copies the disputes into an unmodifiable `EnumMap`, as does `DisputeRepository`. Counts are `DSL.count().coerce(Long.class)`: the Java type only, no SQL cast.
- **Deviation from S-32.8 ("both directions"):** `FlowFactRepository` has only `code(Flow)`, a switch with no default, so a new flow fails to compile until it has a code. Nothing reads a flow back from a row, so a decoder would be dead code, the very thing S-32.1 removed.

**I-37.3 Tests (73, all green; `check` runs spotless, NullAway and ArchUnit):**
- New tests:
  - `FlowFactRepositoryTest.theCodesAreTheStoredOnes`.
  - `DisputeRepositoryTest`, which took over the stored-ranks and decode tests from `DisputeStatusTest`.
  - The flow and dispute DLT tests for a USD currency and a third decimal (4).
  - `oneWalletUnderTwoEventIdsCountsOnce`.
  - `todayIsIndiasDateBetweenItsMidnightAndUtcs` (00:05 IST).
- Removed: `anEventAMinuteBeforeMidnightInIndiaLandsOnThatDay` (S-32.2). In `SlotTest`, the two `day()` tests became one bucketing test.
- `SummaryApiTest` writes its rows through the repositories, so it no longer knows the table layout or the codes.
- **A cost of S-31.5 not logged before (like S-34.3's USD):** `disputesAreSummedPerStatus` isolated itself with its own currency (`ZDA`), which the INR check now refuses. It now checks growth (sum and count) between two reads, as the Wallet count already did.
- The Wallet tests wait on a marker Wallet with a fresh Wallet id on the same key: a second WalletProvisioned for the same Wallet no longer shows as a new row.
- e2e: `ReportingProjections.wipe()` truncates `flow_fact`. **e2e green on a fresh stack, 2026-11-29: 10 of 10 in 3 min 33 s**, including both rebuild replays (`ReportingRebuildTest`). The user's local stack was stopped for it, since the two stacks publish the same host ports, and started again afterwards.

**I-37.4 Docs:** `docs/schema.md` (tables, the flow code, the ADR-0004 checks, the index, the registry, grants, a note that `flow_fact` holds both flows so emptying it loses both). `CONTEXT.md` (the Fact's flow, Wallets keyed by Wallet id). **ADR-0014 amended 2026-11-29**: a Wallet row is keyed by its Wallet id; facts are rows in one table.

**I-37.5 The local database:** the user's compose volume still has the old reporting schema, which Flyway will reject (checksums). Wiping only the `reporting` database (drop and recreate `public`, owned by `reporting_migrator`, `USAGE` to `reporting_app`), then running `migrate-reporting`, leaves the other services' data alone. **Done by the user, 2026-11-29:** V1–V3 applied to an empty schema; checked: `flow_fact`, `wallet(wallet_id)`, `dispute`, and `reporting_app` has SELECT and INSERT on `flow_fact`. The consumer groups still hold their offsets, so the old rows come back only if the groups are reset to earliest.
- Who: Claude (build), on the user's decisions.

## I-38. Reporting follow-up (S-36, branch `m4/reporting-walkthrough`)

**Built 2026-12-01, committed as 3b0d120, pushed 2026-12-04.** No migration. `check` green: libs/platform 136 tests, reporting 81; every module's main and test code compiles. e2e green on a fresh stack, 2026-12-01: 10 of 10 in 3 min 31 s, both rebuild replays included (the user's local stack stopped for it and started again).
- Platform: `Action.VIEW_SUMMARY`, `SummaryResource` (empty), `SummaryPolicies`, `ConsumedEvent.requiredTime()`.
- Reporting: `ReadSummary` enforces before its first read; `Facts` uses `requiredTime()`; `DisputeChangedPayload`'s id is `@NotBlank @Size(max = 255)`.
- Tests: `ReadSummaryTest` (refused, audited, one snapshot; it spies on `ReadStockTotals`, so it has its own context), `DisputeRaceTest` (waits until Postgres shows the second writer blocked), `SummaryPoliciesTest`, `ConsumedEventTest`. `Events` split into `Events` and `TestKafka`; `FlowFactListenerTest` into `FundingFactListenerTest` and `TransferFactListenerTest` (sharing `FactListenerTest`), `StockListenerTest` into `WalletListenerTest` and `DisputeListenerTest`.
- **Each new guard was broken on purpose** (no `enforce`, default isolation, no `WHERE` in the dispute upsert, an inbox that never skips, the old id check) and its test failed. The first blank-id assertion checked the logs and passed anyway, since retries log nothing; it now reads the DLT record's cause header.
- Who: Claude (build), on the user's decisions.

## I-39. Notification walkthrough batch (S-35, branch `m4/notification-walkthrough`, stacked on `m4/reporting-walkthrough`)

**Built 2026-12-01, committed as 040e628, pushed 2026-12-04.** Every item of S-35; no migration. The whole project's `check` is green: platform 136, kyc 245, wallet 410, notification 77, payment 250, reporting 81, money 14. e2e green on a fresh stack, 2026-12-01: 10 of 10 in 3 min 30 s, with the new Inbox check (the user's local stack stopped for it and started again).
- Code: `KycListener`, `WalletListener`, `TransferListener`; eight `…Payload` records with `VERSION`; `Notifications` (one method per Notification, `requiredTime()` inside); `NewNotification` is data and checks only; `NotificationTemplates` public; `NotificationController` and `NotificationExceptionHandler`; `NotificationConstraints`; `NotificationResponse.Page.of`.
- The INR scale needs amount and currency together, which a `@Pattern` can't see, so it's an `@AssertTrue` method on the payload: one on `CarriesAmount` (now its own file) for the single-amount payloads, two on `DisputeHoldPayload`, both calling `ConsumedFormats.hasCurrencyScale`. `ConsumedFormats` is package-private in `api`, since notification has one module (reporting's is in `shared` for its three).
- The old factories' `requireNonNull`s on amounts and Handles went with them: the payload's validation refuses a missing one before `Notifications` sees it.
- Platform: `IdempotencyStore.claim` names its key; the retry Javadoc (and `infra/README.md`, which said the same) now says a retry holds up every partition its thread reads.
- Local setup: no `notification_debezium` in `.env.example`, compose or the init script. Existing databases and `.env` files keep theirs, unused.
- Tests: `Events` / `TestKafka`; `KycListenerTest`, `WalletListenerTest`, `TransferListenerTest` on an abstract `ListenerTest`; `NotificationTemplatesTest` took the wording tests from `NewNotificationTest` and gained the declined Transfer's reasons, which had no test; `aLateNotificationOfAnOldEventIsStillOnTop` (S-35.9); `NotificationConstraintsTest` shares `ServiceTest`'s context.
- e2e: `Inbox.awaitExactly` in `aPaidTopUpFundsTheWalletExactlyOnce`: the three Notifications, each once, though Stripe's event is sent twice. Stricter than S-35.11's "has the two".
- **Each new guard was broken on purpose** (12 ways: blank, long and strict Handles, the INR scale off, off for one hold amount, on for every currency, order by event time, no exception handler, an unregistered constraint, a missing time taken as now, both Transfer Notifications to the sender, an inbox that never skips) and only the expected tests failed.
- **Not tested:** that a failing topic no longer holds up the others (S-35.4's reason). It follows from the three groups and containers; nothing in the suite would notice them being merged again.
- Who: Claude (build), on the user's decisions.

## I-40. kyc walkthrough batch (S-37, branch `m4/kyc-walkthrough`, stacked on `m4/notification-walkthrough`)

**Built 2026-12-05, committed as f2497a2 on `m4/kyc-walkthrough` (pushed).** Every decided item of S-37 (1 to 7, 16 to 25); 8 to 15 stay open. No migration: no column has a length check, and nothing is deployed. kyc `check` green: 244 tests (245 before; the crypto configuration tests went from 12 key-format cases to 6 keyset cases, and 6 tests were added). Every module compiles and passes Spotless. `:e2e:e2eTest` green after the commit: 10 tests (TopUp 5, Reporting 3, ReportingRebuild 2).
- Order: the mechanical items first (250 green), then K21 and K23 (250), K25 (250), K17 Tink (244).
- S-37.1/.3: `kyc.persistence.KycConstraints` (and its test) and `kyc.shared.ClockConfiguration`, each with a `package-info`.
- S-37.2: `KycApplicationSubmitted.TOPIC = KycVerified.TOPIC`; the listener and `OutboxRelayTest` use it.
- S-37.4: `DateOfBirth.parse(raw, today)` rejects anything but ISO `yyyy-MM-dd` (a test covers `1990-02-30`, `1990-4-12`, a time part), unchained. `Command.dateOfBirth` is a `String`; the controller only maps.
- S-37.18: the domain's null tests became "a null is a bug" (NPE); `@NullSource` left `PanTest` and `LegalNameTest`.
- S-37.22: the two guard tests now prove the backstops: inserting a decided application fails on `ck_kyc_application_*`, and deciding an open one throws before any SQL and leaves the row open.
- S-37.24: `KycHistory.latest()` (submitted time, then UUIDv7 id); the repository's `latest()` is gone.
- S-37.21: `JooqCodegen` gained `enumColumns` (column regex to enum class, jOOQ's `EnumConverter`) and an opt-in `instantTimestamps` (`timestamptz` as `SQLDataType.INSTANT`); only kyc sets them. The repository's `column()` became `micros()`, still refusing sub-microsecond times.
- S-37.23: `panAlreadyVerified(Digest)`; `Answered` carries the digest, computed in `prepare` from the opened evidence.
- S-37.25: `resilience4j-spring-boot4` 2.4.0 (it exists for Boot 4; no AOP, no annotations). `RegistryResilienceProperties` is gone; the settings are `resilience4j.*` YAML, `retry-exceptions` included. `KycServiceApplicationTest` checks the starter read them (attempts, 200/400 ms backoff, which exceptions, 2 s, cancel). The catch ladder catches `InterruptedException` on its own.
- S-37.17: Tink 1.24.0. `Keysets` (package-private) parses a JSON keyset with `RegistryConfiguration` (the deprecated overloads would fail `-Werror`) and returns the primitive with the primary key id; a parse failure is unchained. `EvidenceCipher` and `PanHmac` are adapters over `Aead` and `Mac`; `KycCryptoProperties` is two masked strings (`evidence-keyset`, `pan-keyset`), so `requireKeyId`, `decodeKey` and its int flag are gone. Stored key ids are Tink's primary key ids (unsigned decimal). New dev, test and e2e keysets; `application.yml` says to generate with Tinkey.
- Two fixed vectors: a PAN digest from the test keyset, **checked independently with openssl** (`01`, key id, HMAC-SHA256 with the keyset's raw key), and evidence sealed once with the test keyset that must keep opening.
- Swapped keysets fail startup ("is not a Aead keyset"): one key for two purposes can't be configured.
- Not done: guards broken on purpose (I-39 did) (e2e done, green).
- Follow-up, 2026-12-05 (S-37.13, S-37.15): `Pan.toString` is `Pan[***]`; `PanTest` and `IdentityDetailsTest` (which pinned the old mask, and now also refuses `1234F`) follow. New `VerifyKycApplicationRaceTest`: a `@MockitoSpyBean` repository whose `panAlreadyVerified` calls the real query, then waits at a `CyclicBarrier(2)`; the two `handle`s run on their own threads in their own transactions. The loser's `DataIntegrityViolationException` names `uq_kyc_application_verified_pan`, it stays SUBMITTED with no decision event, and its retry (spy reset) is REJECTED `DUPLICATE_PAN` with one `KycRejected`. Its thread helper is inline: wallet's `TestBarriers` is wallet-only (moving it to platform's test fixtures is a wallet-walkthrough candidate). kyc `check` green: 245.
- Who: Claude (build), on the user's decisions.

## I-41. Wallet walkthrough batch (S-38, W-1 to W-6, S-37.14; branch `m4/wallet-walkthrough`, stacked on `m4/kyc-walkthrough`)

**Built 2026-12-05 to 2026-12-07, committed as a68b590 on `m4/wallet-walkthrough` (pushed).** Every item of S-38 (1 to 36) and W-1 to W-6, plus S-37.14 for every service. Migration V8 (S-38.35). `./gradlew check` green on every module: wallet 433, payment 250, kyc 245, platform 144, reporting 81, notification 77, money 15. E2E: green, all 10 (`:e2e:e2eTest`).
- Order as the plan (`notes/build/wallet-batch-plan.md`): mechanical and shared first (jOOQ forced types, `Timestamps.stored`, `TestBarriers` to platform test fixtures), then activity, ledger, wallet, limit, funding, dispute and transfer sweeps, then ArchUnit, then the new behaviour, then docs.
- jOOQ: enum and value converters for every status, kind and decline-reason column, `Currency`, `Instant` timestamps, `LimitTierName`; `ledger_discrepancy.kind` too. Typed getters replaced every string comparison.
- Ledger (S-38.10 to .15): `ReadLedger` (readOnly), `PostToLedger` (MANDATORY at class level, so `mainBalanceId` and `systemAccountId` need a caller's transaction; tests go through a `TestLedger` helper), `OpenLedgerAccounts`; the lock takes the currency.
- S-38.15 built: `LedgerDiscrepancyRepository` runs S-11.11's three checks (account balance vs its Postings, Journal Entry sums, each currency's balances) as one `INSERT … SELECT … ON CONFLICT DO NOTHING` each, so one statement sees one snapshot and a check found again (or by two replicas) stays one open row. `ReconcileLedger` (no transaction of its own) logs at ERROR when it finds something new; `LedgerSchedules` runs it hourly (`flowpay.ledger.reconciliation.interval`) on platform's new `FixedDelaySchedule` (generic `SmartLifecycle`, which `RetentionPurgeSchedule` now extends); gauge `flowpay.ledger.discrepancies.open{kind}` reads the open rows per scrape. A Journal Entry that doesn't sum to zero can't be written (deferred trigger), so that check isn't provoked in tests.
- S-38.34 built (ops, see the correction): `Funding.STALE_AFTER` (1h) and `isStale(now)` (strict), shared by the gauge `flowpay.funding.pending.stale` (`StaleFundingMetrics`) and `CancelStaleFunding` (policy `CANCEL_STALE_FUNDING`, reuses `CancelFunding` under the row lock; already Cancelled answers 200; settled or younger than an hour is 409 `WALLET_FUNDING_NOT_STALE`). `WalletOps` declares the gate. Consequence: payment-service's Top-up is not told; it stays as its dead workflow left it (the next day's Stripe reconciliation still sees the PaymentIntent).
- S-37.14 built: compact constructors on all 22 contract records; the `events` and `activities` package docs say what a missing field does. Test: `WalletAcceptanceTest.aKycVerifiedMissingAFieldProvisionsNothing`.
- Consequences and Claude's calls while building:
  - A second dispute id on the same Funding is a non-retryable `DISPUTE_HOLD_MISMATCH`, checked under the Wallet lock before the insert (else `uq_dispute_hold_funding` would raise a `DuplicateKeyException` that Temporal retries forever). `HoldForDisputeTest` covers it; `ResolveDisputeHoldTest`'s lost dispute uses a second top-up.
  - The dispute id is checked in the adapter's parse step (`DisputeHold.checkedDisputeId`): an empty one is refused, not retried. Only `IllegalArgumentException` from a parse step is non-retryable; `OpenFunding`'s currency mismatch, thrown inside the use case, is now retried (a bug, not a bad request).
  - `FundingLimitTotals` and `TransferWindowTotals` own which statuses count; the repositories take the status. `SettledFundings` was a package-private helper in `funding.usecase` (moved by the review, below).
  - The recipient-tier read before the locks went (both tiers come from `FindLimitTier.named`); `TransferChecks` order: sender status, maximum, main balance, outflow, then recipient status, inflow, cap.
  - `SenderDecline.Reason.code()` is the wire mapping; `ActivityPage.merge` refuses `limit < 1`.
  - ArchUnit: `ownPersistenceOnly` for every feature, `ownTableOnly` for `wallet` and `handle`; the cycle rule ignores dependencies from the generated `jooq` package (its converters name every feature's enums).
  - The transfer customer-id columns have composite FKs to `wallet (id, customer_id)` (`uq_wallet_id_customer`).
- Docs: CONTEXT.md (Disputed account, stale Pending Funding, Ledger discrepancy), schema.md V8, Bruno `/me` shows 409 `WALLET_NOT_PROVISIONED`.
- Who: Claude (build), on the user's decisions.
- **Review (2026-12-07, two-axis code review: standards and spec; the user said "fix them all"), fixed in 8b05903:**
  - Spec: no money, locking or V8 defects found. Open: payment-service's Top-up isn't told of an ops cancel (above); `LEDGER_NOT_ZERO` keeps one open row per kind, not per currency (`uq_ledger_discrepancy_open` has no currency), harmless while INR is the only currency; whether Postgres uses `ix_funding_wallet_pending` with a bound `status` parameter is not checked (no EXPLAIN test).
  - `SettledFundings` (noun helper in `usecase`, against the usecase-only rule) → `funding/protocol/SettleFunding`, a MANDATORY bean: the last step of the lock → find Pending → settle protocol. Rejected: the reviewer's "move the check onto `FundingRepository`" (persistence returns facts and enforces no rule; the throw is the use case's invariant).
  - The 409 moved to `FundingNotStaleProblem` (code `WALLET_FUNDING_NOT_STALE`); its text and the stale gauge's description come from `Funding.STALE_AFTER`, not a written "an hour". `StaleFundingMetrics` reads the clock through `Timestamps.now`.
  - Duplication: `DisputeHoldActivitiesAdapter` release and forfeit share one failure mapping; `ledger/protocol/MissingLedgerAccount` builds the "Wallet has no …" invariant error for `ReadLedger` and `PostToLedger`. The `switch` inside `new CancelFundingResult(...)` became a named method.
  - All five authz `*Policies` use `@NoArgsConstructor(access = PRIVATE)`.
  - `ReconcileLedgerTest` now provokes `JOURNAL_ENTRY_UNBALANCED`: as `wallet_migrator` (the owner) it updates a stored Posting, which the insert-only trigger doesn't see. Wallet tests 434.
  - Kept: `WalletOps` at the service root (same place as `ReportingAdmin`); the `Find*` protocol delegates (ADR-0005); the dispute-hold data clump and `FixedDelaySchedule`'s inheritance (judgement calls, not worth the churn).
  - Found outside the branch: about 165 files on main cite decision-log ids (older work); a separate session was proposed to strip them.

## I-42. Payment walkthrough batch (S-30, S-39, P-1 to P-3; branch `m4/payment-walkthrough`, stacked on `m4/wallet-walkthrough`)

**Built and reviewed 2026-12-24, committed as cc3aabd (pushed, no PR).** S-30.1 to .4, S-39.1 to .18, P-1 to P-3 and the "applied" items; S-39.19 left as a known gap. Migration V11. `./gradlew check` green on every module: platform 155, wallet 435, payment 321, kyc 245, reporting 81, notification 77, money 15. E2E green, 10 of 10. The new Bruno folder (`top-ups/5-what-ops-may-not-do`) has not been run.
- Built in the worktree `/Users/technoflask/Projects/flowpay/payment-build`, because the main checkout holds the user's own uncommitted edits.
- Claude's calls while building:
  - S-30.1: the refund's reason for a broken FundWallet is our own code, `PAYMENT_FUNDING_FAILED`, in `wallet_decline_reason`. ADR-0013, CONTEXT.md and schema.md say so.
  - S-30.2: `BrokenCall` holds the "ask again, alert first and then daily" rule for the Funding release and the questions to Stripe.
  - S-30.3: a Temporal `WorkerInterceptor` in the platform (`platform.temporal.StuckActivityAlerts`), so payment and wallet both get it by auto-configuration. It reads the activity's first-scheduled time, which a real Temporal server keeps across retries (checked with a throwaway probe). When it last alerted is in memory, so a restart may repeat an alert. It skips non-retryable failures (the workflow decides) and steps that give up within a day (the reconciliation). A database failure is described without its message (ADR-0007). An attempt that returns after its own time limit counts as a failure, since Temporal has already dropped it.
  - S-30.4: a Top-up still PAID is the new finding kind `CHARGE_NOT_FUNDED`: in flight on the first look, a mismatch on the second.
  - S-30.4, scope extension: the Dispute workflow alerts when it stops on a broken step. R4 built as "settled": a dispute on a REFUND_FAILED Top-up no longer waits, so the "don't pay by hand" alert goes out. See row 0.42.
  - S-39.10, .11: no `Workflow.getVersion` guard, as decided; ADR-0013 now states that exception (nothing is deployed). `refunded-by-saga.json`, the replay test's history, was recorded again.
  - S-39.13: `recover` answers 202; `DeadWorkflows` picks the reset point. Tested on a real Temporal container: a broken step, a pending timer, a repeated recover.
  - S-39.16: `ck_top_up_settlement` is NOT VALID (rows settled before V11 have neither value); the settlement is read apart from `TopUp`. New 409 codes: `PAYMENT_TOP_UP_SETTLED_OTHERWISE`, `PAYMENT_TOP_UP_REFUNDED_AT_PROVIDER`, `PAYMENT_TOP_UP_NOT_RECOVERABLE`.
  - S-39.17: the start is bounded by a gRPC deadline, since the SDK alone retries for a minute; the start and its answer share one 10 s wait. `Retry-After` is 30 s.
  - S-39.18: a counter in Temporal's metrics scope, `top_up_payment_webhook_missed`. The "3 in an hour" rule, and S-39.17's "Temporal is unreachable" alarm, come with the deploy's monitoring.
- Review (standards and spec, two agents), fixed before the commit: database text in the stuck-step alert; the 20 s worst case of a start; two operator messages that named a step nobody can take; `UnavailableProblem` and `ActivityFailures` shared by both features (`payment.shared.api`, `payment.shared.workflow`); the last hand-written private constructors; `StripeConfiguration` package-private again; a test for `refundFailedAfterSuccess` breaking; "restart" → "recover".
- Known limits, left as they are:
  - A `refund.failed` heard while the release is stuck is recorded only when the release heals; the row says REFUNDED until then.
  - S-39.12: between the check at Stripe and the settlement's Update, a refund could be made and break in the same instant. Only for a Top-up not yet held; very narrow.
  - A REFUND_FAILED Top-up that Stripe refunded later (from its dashboard) stays REFUND_FAILED: no endpoint records it, and the 409 now says so.
- Who: Claude (build), on the user's decisions.

## I-43. API gateway in code (S-40, branch `m5/gateway` from main)

**Step 1, a gateway that only routes.** New module `services/gateway-service`, port 8080; ADR-0015.

**I-43.1 The route table is Java, one bean per service (`Routes`), not YAML.** Rate limits (step 4) need a function that says who a request counts against, which YAML can't hold. `/api` is taken off before forwarding; Stripe's two webhook paths have no `/api` and are the only ones open without a token.
- Who: Claude.

**I-43.2 When a service doesn't answer, the status says whether anything may have happened.** No connection: 503 with `Retry-After`, nothing was carried out. Timeout: 504. Broken connection: 502. The last two say "it may still have been carried out, use the same Idempotency-Key". A service's own error passes through untouched.
- Interview: *"The gateway times out on a transfer. What does the client do?"*

**I-43.3 One 15 s timeout for every service, 2 s to connect.** Longer than the 10 s payment-service may take to start a top-up. Deviates from S-40.7: row 0.43.

**I-43.4 The gateway runs on virtual threads,** because its work is waiting for services.

**I-43.5 Forwarding is fixed to HTTP/1.1.** Found by a test: Java's HTTP client offers an upgrade to HTTP/2 on each new connection, and every request with a body then failed with a 502 against the stand-in service. Our services speak HTTP/1.1 anyway.

**I-43.6 The convention plugin is split: `spring-app` (web, security, tracing) and `spring-service` on top of it (events, jOOQ, Postgres).** The gateway has no database. Spring Cloud 2025.1.6, the train for Boot 4.1.
- Rejected: Spring Cloud 2026.0, which is built on Boot 4.2.

**I-43.7 `libs:platform` gives the gateway its token check for free,** so step 1 already refuses a request without a valid token. Its staff rules match `/v1/ops` and `/v1/admin`, though, not `/api/v1/…`: until step 2, a Customer's request to a staff path is forwarded and refused by the service.

Tests: each of today's endpoints reaches its service (five stand-ins on real ports); unlisted paths are 404; path, query, body and token arrive unchanged; webhooks byte for byte; a request is never sent twice; one trace; the log line holds no query or token.

**Step 2, the staff roles at the gateway.** ADR-0010 and ADR-0015 amended.

**I-43.8 The gateway reuses the platform's staff rule instead of having its own.** The rule was tied to `/v1/ops` and `/v1/admin`; the gateway now declares an `ApiPrefix("/api")` bean, in the same class as its route table, and the rule matches under it. The services declare none and keep both their guards (S-40).
- Why: one place says which paths need which role, so a new staff role covers the gateway too.
- Rejected: a second filter chain in the gateway (a copy that can drift); a property in `application.yml` (the prefix would be written in two places).
- Cost: the platform library knows that a prefix can exist.
- Who: Claude.

**I-43.9 A staff path refused at the gateway answers `ACCESS_DENIED`,** not `PAYMENT_OPS_ONLY` or `REPORTING_ADMIN_ONLY`. `/v1/ops` belongs to two services, so one code per role can't name the right one, and naming it would mean the gateway knowing the services' domains. The refusal comes before the route table, so an unknown staff path is also a 403 to a Customer.
- Interview: *"Why check the role at the gateway if the service checks it anyway?"* It stops the request early; the service's check is the one that counts.
- Who: Claude.

**I-43.10 `Location` is rewritten from `/v1/…` to `/api/v1/…`.** A bug from step 1: a service names a new Transfer by its own path, which is a 404 at the gateway. The only thing the gateway changes in an answer.

**I-43.11 Bruno calls the gateway for everything.** The five address variables stay, all set to the gateway's: they still say which service answers, and one can be pointed at a service directly when debugging. Rejected: one `apiUrl`, about 75 edits for the same requests.

**I-43.12 Two filter chains, told apart by the `Authorization` header; one bean of access rules for both.** With the header: the platform's chain, no session, no CSRF. Without: the browser's chain, with login, session, CSRF and logout. Who may reach which path moved out of the platform's chain into `AccessRules`, which both apply.
- Why: a second copy of the staff rules could drift. `Authorizer` now reads the caller from any verified login, not only a JWT, so a browser session's refusals are audited too.
- Who: Claude.

**I-43.13 `LongestLogin`, a small filter, ends a login an hour after the password.** It compares the ID token's `auth_time`, which survives refreshes, with the clock on every request, then does a full logout. Exact, where Keycloak's limit would have been up to 5 minutes late.
- Rejected: ending Keycloak's old session at each new login (more calls, and a failed one brings the short hour back); the session's creation time (a session can exist before the password is entered).
- Who: Claude; needed because of S-40.11's test.

**I-43.14 Keycloak's addresses are written out in the gateway, not discovered at startup.** So the gateway starts, and serves Bruno, while Keycloak is down; and in Docker the browser and the gateway need different addresses for it. Cost: Keycloak's paths are in our code.

**I-43.15 A failed refresh has two answers.** Keycloak refused → the login is over: session ended, 401. Keycloak didn't answer → 503 with `Retry-After`, and the session stays, so a short Keycloak outage logs nobody out. Calls to Keycloak time out (2 s to connect, 5 s to answer); Spring's default is no timeout.
- Interview: *"Keycloak is down for a minute. What do logged-in users notice?"* Nothing while their access token is valid; after that a 503, and the same session works again when it's back.

**I-43.16 The tests log in through a stand-in Keycloak that really checks the exchange** (client secret, PKCE verifier, each code used once), and a small test browser that keeps cookies. Then the packaged gateway ran against a real Keycloak in a throwaway container: login, roles, refresh, logout, both limits, CSRF. That run is what found the hour's problem; a stand-in only does what we believe Keycloak does.

**I-43.17 Two limit filters, one on each side of the login check.** `LimitByAddress` runs before Spring Security and counts who we can't name; `LimitByCustomer` runs inside it, after the token or session is checked and before the role check.
- Why the second isn't in the route table: it would miss refused staff paths, and each refusal writes an audit line, so a Customer could flood the audit log. One bean adds it to every filter chain.
- Rejected: the gateway library's own limiter. It sees only forwarded requests, so neither logins nor refusals.
- Not counted by Customer: requests answered earlier in the chain, such as a write without its CSRF token. Cheap, and nothing is audited.
- Who: Claude.

**I-43.18 A caller with a token is counted by address only when the token is refused.** Only checking it tells whether it is good. Once 20 a minute were refused, that address's tokens aren't checked at all until some come back.
- Cost: someone sending good tokens from the same address is refused too. Only Bruno sends its own token; browser sessions aren't affected.
- Who: Claude.

**I-43.19 An IPv6 address counts as its first 64 bits.** One home or server usually gets that whole range, so it could otherwise use a new address, and a fresh limit, per request. `X-Forwarded-For` is ignored until Caddy is in front (step 6).
- Who: Claude.

**I-43.20 The counters have no maximum number.** A maximum would drop counters still in use when full, and give those callers a fresh limit. Unused ones go after two minutes. Cost: an attack from millions of addresses at once uses memory.
- Who: Claude.

**I-43.21 Locally a Customer gets 30 transfers a minute, not 10.** Bruno's money folder sends 11 as one Customer within seconds.
- Who: Claude.

**I-43.22 A breaker opens when half of the last minute's requests failed, of at least 10; it tries 3 again after 10 seconds.** Resilience4j directly, one breaker per service, webhooks sharing payment's (S-40.7).
- Why a time window: with a count of the last N requests, yesterday's failures would still weigh on a quiet service.
- Rejected: Spring Cloud's breaker filter. It moves each request to another thread and adds its own 1-second timeout, shorter than an honest top-up start.
- Cost: with fewer than 10 requests a minute a dead service never opens it, and each caller waits out the timeout. Also, a bug that answers 500 on one path can open the breaker for the whole service when that path is most of its traffic (S-40.7 counts server errors).
- The numbers are starting values, not measured.
- Who: Claude.

**I-43.23 The gateway reads the whole body before calling the service, up to 1 MB; a client that pauses for 10 seconds gets a 408.** A bug since step 1, found by a flaky breaker test.
- What went wrong: the gateway library reads the client's body on the HTTP client's thread, while sending it. When a client stalled, the gateway answered 504, but that thread went on reading a connection buffer Tomcat had already reused. It swallowed the start of the next client's request, who got a 400. Anyone could cause it on the public webhook path.
- It also made a stalled client look like a hung service, so a few of them could have opened payment's breaker for everyone.
- Rejected: only teaching the breaker to ignore half-read bodies (built first). It hid the second problem and left the first.
- Cost: up to 1 MB of memory per request, and no streaming; nothing of ours needs it.
- Tomcat's default wait was longer than 40 seconds, seen on the packaged gateway; the tests had shortened it.
- Who: Claude.
- Interview: *"Tell me about a concurrency bug you found."* A request object used by a thread that outlived the request.

## I-44. Kafka image upgrade (PR #75, branch `fix/kafka-startup-crash` from main)

**I-44.1 Kafka runs on `apache/kafka-native:4.4.0`, locally and in tests.** 4.3.1 sometimes crashes while starting; it failed the CI run on `main` after the gateway merge, and is probably the crash seen once in I-31.4.
- Why: a bug in the image (KAFKA-20314). Two threads look up the current user at the same moment during startup, and the C library's lookup isn't safe for that. Fixed in 4.4.0.
- Measured on the startup step: 4.3.1 crashed 8 times in 600 starts, 4.4.0 never in 1,600.
- Rejected: retrying the container start in tests. It hides the crash, and doesn't help the local stack.
- Cost: 4.4.0 reads data written by 4.3.1, but going back afterwards was not tested and may not work.
- Who: Claude found and proposed it; the user approved the merge.
- Interview: *"How do you deal with a flaky test?"* Find the cause, then measure before and after, because one green run proves nothing about a 1% crash.

## I-45. Tests that don't depend on timing, and fewer CI minutes (PR #76, branch `fix/webhook-test-race` from main)

**I-45.1 A test waits for the thing it checks, never for something that happens just before it.** The CI failure after PR #75 was a test that saw the row change and checked the wallet call that follows it. The audit found the same shape in the refund and dispute workflow tests (alerts written after the recorded step) and in the replication-slot test (a heartbeat could catch up before the lag was read).
- Proof: with every recorded call slowed by 300 ms, three of the old workflow tests failed and none of the fixed ones.
- Rejected: automatic retries of failed tests. They hide races, including real ones in the application, and still cost the minutes.
- Who: the user asked for deterministic tests; Claude found and fixed them.
- Interview: *"How do you find flaky tests?"* Slow down the step the test races against. Repeating the suite, even under load, mostly passes.

**I-45.2 A short timeout in a test applies only to the case that waits it out, or has room for a slow machine.** Examples: the gateway tests gave every service 1 s to answer (now 3 s), the top-up start had 2 s (now the real 10 s, or 5 s where a test waits it out), the end-to-end payment window was 15 s (now 30 s).
- Cost: the tests that wait a timeout out take a few seconds longer.
- Who: Claude.

**I-45.3 Tests don't race the clock or the machine's core count.** An open breaker is moved to half-open by the test instead of sleeping past a shortened wait; dates come from a stopped clock; the loser of a database race is awaited in `pg_stat_activity` instead of after a 300 ms sleep; tasks that must run at once get their own threads, because Java's common pool has one thread on two cores.
- Who: Claude.

**I-45.4 A merge to main isn't tested again if its pull request passed on exactly the same files.** The script compares the merge's tree with the branch's and looks up the branch's passing run; anything unclear runs everything. Main then only compiles and checks, which also refreshes the Gradle cache. Changes to only Markdown or Bruno files start no run. Amends I-9.6.
- Why: the repo is private, so minutes are limited, and the merges of PR #74 and #75 were byte for byte what their pull requests had tested.
- Rejected: no run on main at all. A branch that is behind main merges into code nobody tested, and GitHub's branch protection, which would prevent it, isn't set up here.
- Cost: main loses its second, repeated run, which twice caught a rare failure by luck.
- Who: Claude (tooling).

## Changelog

- 2026-11-09: created from ADR-0001–0012, issues #1–#13, PRs #14–#28, the service docs, HANDOFF-9/10, and the code on `m1/verify-kyc` and `m1/notification-inbox`.
- 2026-11-09: split into System design and Implementation. Fixed 0.1, 0.3, 0.4, 0.5, 0.8 and 0.11, and the docs half of 0.2. Added I-3.6, I-4.4 and I-4.6.
- 2026-11-09: #11 built on `m1/provision-wallet`; added I-8.0 and I-8.3–I-8.9.
- 2026-11-09: M1 stacked as `m1/submit-kyc` → `m1/verify-kyc` → `m1/provision-wallet` → `m1/walking-skeleton` (notification and #13). Fixed 0.9; added I-7.6, I-7.7 and I-9.9.
- 2026-11-09: added I-9.10 after a container-start failure in PR #31's CI.
- 2026-11-09: M1 merged to `main` (#28–#31). Decided 0.7 as S-3.7: migrations run in a deploy step, never in the service. Added I-2.4 (UTC timestamps) and corrected I-2.1.
- 2026-11-10: PR #32 merged; M0 and M1 closed. The log moved to the private `notes` branch. Added S-10.1 (roadmap: M2 P2P money with Limits, M3 Pots, M4 gateway), S-10.2 (M2 scope), S-10.3 (Balance Cap over the Wallet's Ledger Accounts) and S-10.4 (M2 slices #33–#39). Created milestone M2.
- 2026-11-10: #33 schema session. Added S-11 (M2 ledger and money design), I-10 (M2 schema in code), 0.12 (#34 blocking instead of 409) and 0.13 (ledger ownership direction). Schema committed on `m2/schema`.
- 2026-11-10: provisioning fixed on `m2/schema` (9493fb9), before #35 as I-10.7 requires; I-10.6's "until #35" is now done early. Added I-11.
- 2026-11-11: #34 design discussion and build on `m2/idempotency` (stacked on `m2/schema`). Added I-12 and 0.14 (ADR-0012's code list, open).
- 2026-11-11: 0.14 resolved, ADR-0012's platform code list amended with the four #34 codes.
- 2026-11-11: #35 built on `m2/ledger` (stacked on `m2/idempotency`). Added I-13 and 0.15 (ADR-0006's single entry point, open). After the Sonnet review: I-13.12 and 0.16 (ADR-0012 code prefixes, open).
- 2026-11-12: 0.15 and 0.16 resolved (ADR-0006 reworded; decline codes prefixed `WALLET_`). `Money` moved to `libs/money`. Added I-13.13; I-13.10 superseded; S-11.7 codes renamed.
- 2026-11-12: #36 design session. Added S-12 (Transfer design); I-10.5 amended by S-12.6.
- 2026-11-12: #36 built on `m2/transfer` (stacked on `m2/ledger`). Added I-14; 0.17 and 0.18 open.
- 2026-11-12: 0.17 and 0.18 resolved as S-12.12 (ADR-0010 amended) and S-12.13 (Handles stored on the Transfer; S-11.14 and S-12.4 amended). Controllers split (I-14.8).
- 2026-11-13: #37 design session. Added S-13 (Limits design); Funding Limit decided for M3; stacked windows added to S-9.
- 2026-11-13: #37 built on `m2/limits` (stacked on `m2/transfer`, b787a32). Added I-15; 0.20 open (second Customer Ledger Account in the database).
- 2026-11-13: #37 reviewed by three Sonnet reviewers; fixes 0db53c8 on `m2/limits`. Added I-15.8; amended S-13.1, S-13.5, S-13.6; 0.20 updated; 0.21 and 0.22 open; two M3 items in S-9.
- 2026-11-13: 0.20 deferred to M3; 0.21 fixed by the `WindowTotals` port (I-15.9; I-15.1 and I-15.3 amended); 0.22 fixed, ADR-0006 reworded (b7950b3 on `m2/limits`).
- 2026-11-13: #38 design session (S-14) and build on `m2/activity` (stacked on `m2/limits`, c09eb9b). Added I-16; ADR-0005 amended for views.
- 2026-11-13: #38 reviewed by three Sonnet reviewers; fixes c5c6e03 on `m2/activity`. Added I-16.2; S-14.1 corrected; ADR-0008 amended; 0.23 and 0.24 open.
- 2026-11-13: 0.23 fixed (the policy is asked about every listed Transfer; ADR-0010 bullet for lists) and 0.24 accepted and documented, 04b346f on `m2/activity`. Added I-16.3.
- 2026-11-13: #39 design session. Added S-15 (M2 end to end).
- 2026-11-13: #39 built on `m2/e2e` (stacked on `m2/activity`). Added I-17; S-15.1 corrected (recipient-cannot-receive is reachable via C).
- 2026-11-16: the user tested M2 in Bruno, folder by folder, then the whole Money folder: green. Added I-17.5 (eight folders, measured waits, Activity paging; I-17.4 amended). M2's first CI run caught a test-threading bug; added I-17.6 (fix bbbcd8b). PRs #41–#47 merged into `main` in stack order; #33–#39 and milestone M2 closed.
- 2026-11-17: cleanup after M2 began. Added I-18.1 (no Optional parameters; `@Nullable` instead), on `cleanup/no-optional-params`.
- 2026-11-17: Added I-18.2 (`@Nullable` only for legitimate null; every main package `@NullMarked`; NullAway enforces), on `cleanup/no-optional-params`.
- 2026-11-17: Added I-18.3 (`api/dto` and `usecase/exception` sub-packages; ArchUnit rules for DTO access and `@NullMarked`), on `cleanup/package-layout`.
- 2026-11-18: Added I-18.4 (persistence returns facts, use cases build policy inputs; ArchUnit `persistenceKnowsNoAuthorization`); I-16.3 shape superseded. On `cleanup/package-layout`.
- 2026-11-19: Added I-18.5 (`SendTransfer` in named steps; both Main Balance ids before the lock) and I-18.6 (Activity queries return `TransferWithParties`; the sender's reason is decided in the use case; I-18.4's open item closed). On `cleanup/package-layout`.
- 2026-11-19: Added I-18.7 (`FundingActivity` moved to `funding/usecase` on top of `FundingActivityQuery`; `SenderDecline.reasonFor` made private). On `cleanup/package-layout`.
- 2026-11-19: M3 design session. Pots shelved (S-10.1 amended); added S-16 (Stripe pay-in design, Temporal as ADR-0013 draft); two S-9 items resolved; S-13.2's Funding Limit kept by S-16.16. Created milestone M3 and issues #49–#56 (S-16.19).
- 2026-11-19: #49 design session. Added S-17 (Temporal storage, contracts split, activity versioning, activity adapter in `funding/api`, trust boundary, no outbox in payment-service, test-only smoke test). #49 and #51 acceptance updated.
- 2026-11-19: #49 built on `m3/temporal-skeleton`. Added I-19.1–I-19.6 (Kafka opt-in in the platform, contract shapes, auto-discovered workers, local Temporal images, payment baseline migration, Temporal tests) and section 0 row 0.25 (Temporal's databases created by the init script).
- 2026-11-20: #50 step 4 on `m3/funding-lifecycle` (cf0259b): FundWallet completes a Pending Funding, Transfers count Pending Fundings for the Balance Cap, dev trigger deleted. Added I-20.10–I-20.14 and row 0.28.
- 2026-11-20: #50 step 5 on `m3/funding-lifecycle` (6dc6377): Cancel Funding and the `CancelFunding` contract. Added I-20.15.
- 2026-11-20: #50 step 6 on `m3/funding-lifecycle` (0b50f1e): the WalletActivities adapter and its Temporal tests. Added I-20.16–I-20.19.
- 2026-11-20: FundWallet on a Cancelled Funding is now a non-retryable `FundingCancelled` failure (your choice, option 3). S-18.4 amended, I-20.17 rewritten, row 0.28 updated.
- 2026-11-20: #50 step 7 on `m3/funding-lifecycle` (f6c0867): Activity shows Pending and (on request) Cancelled Fundings, `GET /v1/fundings/{id}`, Funding limits and the Balance Cap's `reserved`. Added I-20.20–I-20.23. Step 6's commit amended with your style edits (now 7701fe8).
- 2026-11-20: #50 step 8 (61522e1): glossary, context map and Bruno; branch `m3/funding-lifecycle` pushed, no PR. Added I-20.24. #50 built.
- 2026-11-20: #51 design session. Added S-19 (Top-up happy path); resolves S-16.5's open choice (Update-With-Start).
- 2026-11-20: #51 built on `m3/top-up-happy-path` (stacked on `m3/funding-lifecycle`). Added I-21; rows 0.29 (currency) and 0.30 (no-Wallet status) open.
- 2026-11-20: rows 0.29 (currency from the client, checked by Wallet; no copied strings) and 0.30 (409) fixed. Added I-21.12. #51 committed (f05dd85..c37c0de) and pushed, no PR.
- 2026-11-20: #52 design session. Added S-20 (webhook, timeout, `processing` polling, FAILED Top-up); resolves #51's left-behind PENDING Funding.
- 2026-11-20: #52 built on `m3/webhook-timeout` (stacked on `m3/top-up-happy-path`). Added I-22. Committed as one commit (28ee63c; the timeout and webhook halves share files) and pushed, no PR.
- 2026-11-21: #53 design session began. Added S-21.1–S-21.8 (refund states, `walletDeclineReason`, `PAYMENT_REFUND_FAILED`, the refund call and its key, DISPUTED, the 30-day wait after success, the pending loop, dashboard cancel, REFUNDED_MANUALLY by an `ops` endpoint, the webhook's late REFUND_FAILED, getVersion and stranded Top-ups, routing refund events by `payment_intent`).
- 2026-11-21: #53 built on `m3/refund` (stacked on `m3/webhook-timeout`), committed as 461ae8f and pushed, no PR. Added I-23; row 0.31 (`OPS_ONLY` → `PAYMENT_OPS_ONLY`, your call) fixed.
- 2026-11-21: `Saga` refactor on `m3/refund` (b5fbb7a, pushed). Added S-21.13 (the Top-up's compensations through Temporal's `Saga`), I-23.10, row 0.32 (release after a declined FundWallet doesn't alert on DECLINED).
- 2026-11-21: I-18.1 broken again in `HandlePaymentEvent` (found by you); fixed and enforced by an ArchUnit rule (3973644, `m3/refund`).
- 2026-11-21: broken compensations (673f383, `m3/refund`, pushed). Added S-21.14 (the refund holds REFUND_NEEDS_ATTENTION for ops; the release fails the workflow task), I-23.11, row 0.33.
- 2026-11-21: the release retries Cancel Funding with alerts instead of failing its workflow task (39d3d8d, `m3/refund`, pushed; your call). S-21.14 amended, I-23.12, row 0.33 updated.
- 2026-11-23: review of Claude-only decisions. Rows 0.25, 0.27 and 0.28 accepted (your calls); S-16.16's Funding Limit marked confirmed.
- 2026-11-23: #54 design session. Added S-22 (disputes, minimum). Corrections from Stripe's docs recorded there (late wins, ten statuses, opaque dispute id). Row 0.20's database test is now due with S-22.9's `DISPUTED` kind.
- 2026-11-23: #54 build, part 1: Disputed account and the dispute-hold row in wallet-service. Added I-24; S-22.8 amended (₹0 holds post nothing); S-22.10 extended to CLOSED; row 0.20 closed.
- 2026-11-23: #54 build, part 2: the Dispute record in payment-service. S-22.1 amended (REFUND_FAILED, REFUNDED_MANUALLY, REFUNDED not waited on), S-22.4 amended (WON and LOST written after their money), S-22.6 amended (null shortfall until the hold; no record for an unknown `pi_`). Added I-24.7.
- 2026-11-23: #54 build, part 3: dispute webhook routing. Added S-22.12 (own endpoint, cross-alert, allowlist, currency and unknown status) and I-24.8; S-22.3 amended (hold capped at the Top-up's amount).
- 2026-11-23: #54 build, part 4: the Dispute workflow. S-22.1 amended twice (AWAITING_PAYMENT in flight; closing alerts for every no-hold case), added S-22.13 (a refused money step waits for an operator) and I-24.9.
- 2026-11-23: #54 build, part 5: the Customer sees the hold. S-22.11 amended (notify confirmed with its reasoning; Activity option C; the top-up named; wording). Added I-24.10.
- 2026-11-23: ops authorization question before #55. Added S-23 (`/v1/ops` prefix and edge gate, per-service code, permissions deferred) and I-25; ADR-0010 amended. Row 0.31 kept.
- 2026-11-24: #55 design discussion. Added S-24 (reconciliation: all movement kinds, match by own id, both directions with a lag, gross amount and fee absorbed, mismatch table with CLEARED vs RESOLVED, page retries and a dead man's switch, IST days).
- 2026-11-24: #55 built on `m3/reconciliation` (a777501, stacked on `m3/disputes`). Added I-26.
- 2026-11-25: #56 design discussion. Added S-25 (one trace of short spans through Temporal, webhook span link and `top_up_trace` side table, CI end to end with WireMock and real containers, payment window as config-driven workflow input with a production floor, decline-then-retry and timeout scenarios, smaller limits for local/e2e; 3DS on test cards open). S-20.3 superseded by S-25.5.
- 2026-11-25: #56 built on `m3/e2e` (be115b8..7d33abf, stacked on `m3/reconciliation`). Added I-27 and rows 0.34–0.36.
- 2026-11-25: rows 0.34–0.36 accepted. Bruno against Stripe test mode runs in its own session; M3 merges whole after it.
- 2026-11-25: first Bruno run against Stripe test mode: `any` challenged `pm_card_visa` (I-27.1 was wrong). Added S-26.1 (3DS `automatic`), I-28.1 and row 0.37; S-16.15, S-25.8 and I-27.1 amended.
- 2026-11-25: Bruno folder 4 in Grafana: the webhook's link sat on `secured request`, not the root span. Added S-27.1 and I-29.1.
- 2026-11-25: Money folder 5 walkthrough: the Funding rules in its docs were unchecked and two docs were stale. Added S-27.2.
- 2026-11-25: e2e green with the `automatic` stub; WireMock vs test mode reconsidered, S-25.4 kept (S-27.3). Bruno run against Stripe test mode done; committed 0d1d800..215e54f on `m3/e2e`.
- 2026-11-25: M3 PRs #57–#64 opened; first CI run: Linux-only nanosecond test failures and a Postgres healthcheck race. Added I-30.
- 2026-11-26: scope after M3 decided: added S-28 (authz → gateway + resilience → pay-outs → maybe AML).
- 2026-11-26: authz design session. Added S-29 (admin beside ops, staff only via realm config, daily aggregates only, reporting service from Kafka with fact tables, no permission layer, payment-service dispute events, no support tickets); S-28.1 amended.
- 2026-11-26: settled S-29's open items: added S-29.10 to S-29.13 (no suppression and daily buckets only, today partial, one summary endpoint with current stocks, `reporting-service` and its schema).
- 2026-11-26: #65 built on `m4/dispute-events`: S-29.8 amended (key = Top-up id; first-seen WON publishes Won only), I-31 added, row 0.38.
- 2026-11-26: #66 design: S-29.6 amended (reporting keeps the platform inbox), S-29.14 added (admin guarded twice, `REPORTING_ADMIN_ONLY`), row 0.39.
- 2026-11-26: #66 built on `m4/reporting-skeleton`: I-32 added (`StaffRole`/`StaffGate`, staff permits audited, skeleton, dev admin), row 0.40; ADR-0010 amended, ADR-0014 added.
- 2026-11-26: #67 design: S-29.15 to S-29.18 (a group per projection, no `ce_time` to the DLT, event-id key, 15-minute UTC slot); S-29.5 and S-29.6 point at S-29.18. Built on `m4/flow-facts`: I-33; ADR-0014 and issue #67 updated.
- 2026-11-26: #68 design: S-29.19 to S-29.24 (Wallet keyed by event id, no Wallet status, disputed amounts summed per currency, explicit rank compared in the upsert, the rebuild procedure, groups and DLT); S-29.12, S-29.13 and S-29.17 amended. Built on `m4/stocks`: I-34; ADR-0014 and issues #68 and #69 updated.
- 2026-11-26: #69 design: S-29.25 to S-29.29 (sums per currency with counts and empty lists, the meaning of `days`, the service clock with days filled in Java, one snapshot, an index on `slot`). Built on `m4/summary`: I-35; issue #69 updated.
- 2026-11-27: #70: S-29.30 to S-29.33 (growth from a quiet read, counted across midnight; every dispute outcome in CI and a won one in Bruno; Customer, ops and no-token refusals; the rebuild proven by a replay onto the rows and one into an empty database). Built on `m4/e2e`: I-36.
- 2026-11-27: Postgres `max_connections=200` for the local and e2e stacks, after the last services to start got no connection (I-36.4).
- 2026-11-27: whole-project review: S-30 added (R1–R3: refund on a broken FundWallet, wait on a broken cancel/status, 15 min then 24 h alerts, a breaks-test per step). Not built.
- 2026-11-27: walkthrough, reporting-service top level: S-31 added (`CurrencyTotal` enforces its sum, `reporting.shared`, a version per payload, flattened and renamed payload records, INR and scale checks per ADR-0004, one registry per service in one place). Not built.
- 2026-11-27: walkthrough, reporting-service `flow`: S-32 added (the dead `Slot.day()` goes and the real day rule is tested, `DAY_ZONE` to `shared`, topic constants in contracts, a long count). Then S-32.7 (modules reach each other through use cases; reporting now, wallet and payment when their walkthroughs come) and S-32.8 (one `flow_fact` table; impact still to analyse). Not built.
- 2026-11-29: walkthrough, reporting-service `stock`: S-33 added (payload-to-domain helpers like `Facts`, the wallet table keyed by Wallet id, `DisputeStock` renamed `Dispute`, S-31.5/S-32.6/S-32.7 extended to stock, and S-33.3: `rank` stays the one source of the order while `ofRank()` moves to persistence). Not built.
- 2026-11-29: walkthrough, reporting-service `summary`: S-34 added (`Clock` to `shared`, a test at the IST/UTC date split, USD dropped from the tests after S-31.5, `SummaryRange` owns the partial rule, dispute totals as an `EnumMap`). Reporting walkthrough complete. Not built.
- 2026-11-29: S-32.8 impact analysed: V2 and V4 rewritten in place (local database wiped), `flow` as a hand-written `smallint` code, the key stays `event_id`, S-31.5's checks folded into V2; then the whole batch in place (S-31.5 and S-33.2 amended) and the flow code kept in persistence; the "DELETE instead of TRUNCATE" cost corrected (the rebuild never empties a table). Not built.
- 2026-11-29: the S-31 to S-34 reporting batch built on `m4/reporting-walkthrough` (uncommitted): I-37. S-32.8 amended (encoding only); the dispute summary test checks growth since the INR check (I-37.3); `TOPIC` added to every contract record; ADR-0014 amended. e2e 10/10 green.
- 2026-11-30: walkthrough, notification-service: S-35 added (own `Amount` kept, factories to `Notifications` in `api`, small domain fixes, one listener per topic, Handles read tolerantly, exactly two decimals for INR, the redelivery test proves the inbox alone, the event-time check in the platform, the Inbox in arrival order, e2e checks Notifications, small storage, endpoint, test and docs fixes; one `NotificationController` with its own exception handler). Walkthrough complete. Not built.
- 2026-12-01: S-35.14 added: an insert that skips or updates on a duplicate names the key (platform's with the notification batch, payment's five and the ArchUnit rule with payment). Not built.
- 2026-12-01: S-36 added and built (I-38): reporting's second admin guard and audit record (R11, corrects I-35.2), `requiredTime()` moved here from S-35's batch, the missing tests, and the rebuild docs (ADR-0014 and ADR-0009 amended).
- 2026-12-01: the S-35 notification batch built on `m4/notification-walkthrough` (uncommitted): I-39. e2e 10/10 green.
- 2026-12-04: reporting and notification walkthroughs closed. The notification batch committed as 040e628; `m4/reporting-walkthrough` (051950e, 3b0d120) and `m4/notification-walkthrough` pushed, no PRs. Next walkthrough: kyc.
- 2026-12-05: walkthrough, kyc-service: S-37 added (earlier rules applied to kyc, `DateOfBirth.parse`, Tink for the evidence and the PAN fingerprint, null checks left to NullAway and `@NotBlank`, jOOQ converters, persistence returns facts, the duplicate-PAN query without a join, one read for `/current`, the Resilience4j starter). The review's eight kyc findings logged as open (S-37.8 to S-37.15). Then built on `m4/kyc-walkthrough` (uncommitted): I-40. S-37.5 corrected while building (the listener keeps its constructor, as notification's).
- 2026-12-06: walkthrough, wallet-service started (smallest package first). S-38 added with `activity`: earlier rules applied (W-1 to W-5), `limit + 1` inlined, `ActivityFilter` an enum, `Status` split into `MovementStatus` and `HoldStatus`, `ActivityPaging` kept in persistence, API enum strings spelled out, `ActivityCursor` to `activity.api`. Not built yet.
- 2026-12-07: S-38 `limit`: W-6 currency converter, `wouldExceed` to `Money.exceeds` (S-38.8), `interval` → `Duration` converter (S-38.9); guard finding routed to deploy-readiness. Not built yet.
- 2026-12-07: S-38 `ledger`: `Ledger` split into `ReadLedger`, `PostToLedger`, `OpenLedgerAccounts` in `ledger/protocol` (S-38.10, with the rule that `usecase` holds only use cases), currency folded into the lock (S-38.11), `OpenLedgerAccounts` (S-38.12), small cleanups (S-38.13, S-38.14), ledger reconciliation built in wallet's batch (S-38.15). Not built yet.
- 2026-12-07: S-38 `wallet`: `FindWallet` in `wallet/protocol` (S-38.16), `MoneyResponse` and `WalletProblems` to `shared.api` (S-38.17, S-38.18), `ChooseLimitTier` and `HandleGeneratorConfiguration` (S-38.19), 409 `WALLET_NOT_PROVISIONED` for `/me` (S-38.20), small fixes (S-38.21); L2 and L7 fixed. Not built yet.
- 2026-12-07: S-38 sweep of `funding`, `dispute`, `transfer` by Claude against the baseline (S-38.22 to S-38.33): protocols for ActivitySources, limit ports, `FindLimitTier`, `FindFunding`; `outbox` and `policy` role packages; R7 adapter fix; cancelled replay; sender status before the maximum. Then yours: R6 alert + admin cancel (S-38.34), three migrations (S-38.35), `ActivityPaging` to `activity/protocol` (S-38.36). Not built yet.
- 2026-12-07: S-37.14 decided (compact constructors on every contract record); S-38.34 corrected to ops (0.41). Wallet batch built on `m4/wallet-walkthrough`: I-41.
- 2026-12-07: I-41 review: standards and spec review of the wallet batch, fixes in 8b05903.
- 2026-12-08: walkthrough, payment-service started (smallest package first). S-39 added with the root package (P-1, P-2, the package-info names all three jobs, S-39.1) and `stripe` (P-3, a webhook object of the wrong type alerts, S-39.2; `requires_action` refunds are pending, S-39.3; split by feature, S-39.4). Not built yet.
- 2026-12-24: walkthrough, payment-service complete: `reconciliation` in part (S-39.5 to S-39.8) and `topup` (S-39.9 to S-39.19: daily re-alerts, the row moves before the release, no 30-day refund watch, manual settlement checks Stripe and records who and the reference, `recover` through Temporal's Reset, late webhooks judged by the state diagram, a dying workflow alerts at once, 503 when Temporal is down, the missing-webhook alarm, the won-dispute gap). `dispute` skipped. Not built yet.
- 2026-12-24: payment batch (S-30, S-39) built, reviewed and pushed on `m4/payment-walkthrough` (cc3aabd): I-42, row 0.42. ADR-0013 amended.
- 2026-12-24: every dead letter alerts: S-2.5 amended, I-4.7 added, built on `m4/payment-walkthrough`. Row 0.42 closed (stays as built).
- 2026-12-24: #71 designed and built on `m4/payment-walkthrough`: S-2.7, I-4.8; ADR-0002 amended. S-37.8 (the registry down) stays open.
- 2026-12-24: PR #73 merged to main (266e3e3): every walkthrough batch is in.
- 2026-12-24: API gateway designed: S-40, with the steps in `build/gateway-plan.md`. S-23.1 amended; the deploy-readiness review moves after the gateway. Not built yet.
- 2026-12-24: gateway steps 1 (routing) and 2 (staff roles, Bruno through the gateway) built on `m5/gateway`: I-43, row 0.43. ADR-0015 added; ADR-0009, ADR-0010 and ADR-0012 amended.
- 2026-12-24: gateway step 3 (browser login) built: S-40.12 to S-40.14, I-43.12 to I-43.16; S-40.11 amended after its test. ADR-0009 and ADR-0015 amended.
- 2026-12-24: gateway step 4 (rate limits, account lock) designed and built: S-40.15 to S-40.18, I-43.17 to I-43.21. ADR-0015 amended.
- 2026-12-24: gateway step 5 (circuit breakers) built: I-43.22, I-43.23 (a step 1 bug: stalled clients spoiled other requests). ADR-0015 amended.
- 2026-12-25: Caddy moved from the gateway's step 6 to just before deployment, after the frontend: S-40.19.
- 2026-12-27: PR #74 (gateway) merged to main (41d7488). The CI run on main then failed on a Kafka startup crash; fixed by PR #75 (abfa979): I-44.
- 2026-12-27: flaky-test audit and CI minutes, PR #76 merged to main (a02c798): I-45. I-9.6 amended. The run on main after it took under a minute instead of about twelve.
- 2026-12-28: S-37.8 (the Identity Registry down for long) decided: applications step aside and a scheduled job asks again. Built the same day; ADR-0002 amended.
- 2026-12-28: S-40.14 decided: services check the token's audience. Built the same day; ADR-0009 amended.
- 2026-12-28: PR #77 (S-37.8 and S-40.14) merged to main (1f17a39).
- 2026-12-28: pay-outs decided out of scope: S-28.2. S-16.1, S-28.1, S-9 and S-29's open list amended.
- 2026-12-28: AML / risk scoring decided out of scope: S-28.3.
- 2026-12-29: failure drills on the real stack: S-4.7. wallet-service starts without Temporal: S-4.8. A lost replication slot alerts and has a repair script: S-4.9.
- 2026-12-29: PR #78 (S-4.8 and S-4.9) merged to main (dfd7e78).
- 2026-12-29: Redpanda tried and dropped, Kafka stays: S-4.10. Three recovery faults fixed on `fix/recover-after-outages`: S-4.11.
- 2026-12-29: PR #79 (S-4.11) merged to main (ad3cb38).
