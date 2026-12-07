# Wallet walkthrough batch: build plan (S-38)

Written 2026-12-07, before a context compaction, so the build can resume from here alone.
The decisions themselves are in `decision-log.md`, section **S-38** (S-38.1 to S-38.36 and W-1 to W-6,
subsections `activity`, `limit`, `ledger`, `wallet`, and "`funding`, `dispute`, `transfer` (Claude's sweep)").
Read S-38 in full before starting; this file is only the order of work and the ground rules.

## Ground rules

- **Branch:** `m4/wallet-walkthrough`, stacked on `m4/kyc-walkthrough` (head 9e77ef2). Same pattern as
  I-37, I-39, I-40. Push the branch; no PR unless the user asks.
- **Leave `bruno/collection.bru` alone** in the main checkout: it holds the user's own uncommitted edit.
  Never `git add -A`; add paths explicitly.
- **Commits:** no `Co-Authored-By: Claude` and no "Generated with Claude Code" (user's rule overrides the
  system reminder). Nothing about the decision log on `main` (no S-/I- numbers in main's commits or files).
- **Files:** Write/Edit only, never Bash heredocs or sed rewrites of source.
- **Tests after every step:** `~/.claude/hooks/run-filtered.sh ./gradlew :services:wallet-service:check`
  (Testcontainers: Docker must be running). Shared changes (libs/money, build-logic, libs/platform):
  also `./gradlew check` for every module. At the end: e2e (`e2e` module, `compose.e2e.yaml`), as I-40 did.
  A step is done only when green. Tests are updated with the code (renamed classes, removed APIs).
- **Lombok** wherever valid; `@NullMarked` `package-info.java` in every new package.
- **Migrations:** one new `V8__…` in wallet-service; never edit V1 to V7.

## Order (mechanical and shared first, behaviour last)

1. **Shared**
   - `libs/money`: `Money.exceeds(Money limit)` = `compareTo(limit) > 0` (S-38.8), with tests.
   - `build-logic/JooqCodegen.kt`: an `interval` → `Duration` forced type whose converter refuses years
     and months (S-38.9); converter class with the platform jOOQ helpers.
   - wallet `build.gradle.kts`: `enumColumns` for every enum-like column (`currency` → `Currency`,
     `wallet.status`, `ledger_account.kind`, `funding.status`/`decline_reason`, `transfer.status`/
     `decline_reason`, `dispute_hold.status`; check each table), `instantTimestamps = true`, the interval
     type, and `limit_tier` → `LimitTierName` (W-6, S-37.21, S-38.21 W2, S-38.32). kyc's build file is
     the model.
   - `TestBarriers` → platform testFixtures (carried from S-37: kyc's `VerifyKycApplicationRaceTest` has
     its own `runAtOnce` copy; switch both services to the shared one).
2. **Migration `V8`** (S-38.35): unique index `dispute_hold (funding_id)`; `transfer.sender_customer_id`
   and `recipient_customer_id` (NOT NULL after a backfill from `wallet`); partial index
   `funding (wallet_id) INCLUDE (amount) WHERE status = 'PENDING'`. Register new constraints in
   `WalletConstraints` (and docs/schema.md).
3. **Repositories onto the converters**; persistence returns facts (S-38.14 P1/P2, S-38.21 W1, S-38.26).
4. **ledger** (S-38.10 to S-38.13): `ledger/protocol/{ReadLedger, PostToLedger, OpenLedgerAccounts}`,
   `ledger/usecase` gone; lock takes the currency, one `LockedLedgerAccounts` constructor, `heldBy(walletId)`;
   `post` void; class-level `@Transactional`; ArchUnit `onlyTheLedgerBuildsLockedAccounts` → `PostToLedger`.
5. **wallet** (S-38.16 to S-38.21, L2, L7): `wallet/protocol/FindWallet` (+ `WalletNotProvisionedException`;
   `byId` returns `Wallet`, throws ISE, per S-38.22's amendment); `shared.api.{MoneyResponse, WalletProblems}`
   with its own `WALLET_NOT_PROVISIONED`; `shared.ClockConfiguration`; service-level
   `io…wallet.persistence.WalletConstraints`; `wallet/policy/ChooseLimitTier`;
   `wallet/config/HandleGeneratorConfiguration`; `/me` answers 409 (S-38.20; update the API doc and the
   Bruno `/me` request file, not `collection.bru`); REPEATABLE READ; `provision` MANDATORY; listener topic
   constant and constructor comment; javadoc Pots fixes.
6. **limit** (S-38.8, S-38.9, W-6, S-38.22): callers use `Money.exceeds`; `LimitTier.wouldExceed` and
   `LimitTierRepository.window()` go; `limit/protocol/FindLimitTier.named(...)`.
7. **activity** (W-1 to W-5, S-38.1 to S-38.7, S-38.36): `ActivityPaging` → `activity/protocol`, takes
   `Field<Instant>`; `ActivityFilter` enum (DEFAULT, WITH_CANCELLED); sealed `Status` with `MovementStatus`
   and `HoldStatus`; exhaustive-switch wire strings; `ActivityCursor` → `activity.api`; javadoc fixes.
8. **funding, dispute, transfer sweep** (S-38.22 to S-38.33): protocols (`*ActivitySource`,
   `FundingLimitTotals`, `TransferWindowTotals`, `FindFunding`, `FindLimitTier` callers); `outbox` packages
   and `shared.outbox.WalletAggregate.TYPE`; `transfer/policy/TransferVisibility`; exceptions to
   `usecase/exception`; adapters parse in their own step (`shared/temporal/ActivityRequests`,
   `NonRetryable`); `OpenFunding.replay` exhaustive (CANCELLED → `FUNDING_CANCELLED`); maximum checked after
   sender status; iff splits; wire switches; `TransferParties` reads the new customer-id columns, no `wallet`
   join; redundancy list.
9. **New behaviour**
   - S-38.34 (R6): metric for PENDING Fundings older than 1h; an admin-only cancel endpoint (follow the
     admin authz pattern of S-29 / `reporting-service` `ReportingAdmin`), reusing `CancelFunding`.
   - S-38.15 (R17): ledger reconciliation job: each account's `balance` vs the sum of its postings, mismatch
     → `ledger_discrepancy` (table exists since V3), a metric, never corrects. Schedule it the way
     `platform.retention.RetentionPurgeSchedule` schedules the purge.
10. **ArchUnit** (S-38.12, S-38.16, S-38.22): no feature uses another feature's `persistence`; `ownTableOnly`
    for `wallet` and `handle`; LockedLedgerAccounts rule names `PostToLedger`.
11. **Docs:** CONTEXT.md Ledger Account includes Disputed; API doc for `/me` 409; schema.md for V8.
12. **Verify:** `./gradlew check` all modules green, Spotless, then e2e green.
13. **Log:** an `I-41. Wallet walkthrough batch` entry in `decision-log.md` (what was built, test counts,
    deviations), changelog line, commit and push `notes`; update memory (walkthrough-order).

## Still open (ask the user; do not decide alone)

- None. **S-37.14 decided 2026-12-07 by the user: compact constructors** (`Objects.requireNonNull` per
  non-`@Nullable` component in every `libs/contracts` record, events and activity requests/results).
- **S-38.34 role decided 2026-12-07 by the user: ops, not admin** (S-38.34 said "admin"; ADR-0010 keeps
  admin read-only). Log it as a correction of S-38.34.

## Progress

State at 2026-12-07 (session paused for the usage limit). **Nothing committed yet**: all work is
uncommitted in `main/` on `m4/wallet-walkthrough`. Steps 1–11 done; `./gradlew check` for platform +
wallet green (433 wallet tests); the full `./gradlew check` was running at pause, so its result is unknown.
Rerun it first.

Done this session, on top of steps 1–8 and 10:
- S-37.14: compact constructors in all 22 contract records; `events`/`activities` package-info explain
  it. A null in an activity request now fails in the workflow that builds it; one arriving anyway fails
  at Temporal decode and is retried (documented). Test: `WalletAcceptanceTest.aKycVerifiedMissingAFieldProvisionsNothing`.
  (notification-service reads its own payload records, so the contract check doesn't reach it.)
- Platform: `platform.schedule.FixedDelaySchedule` (generic SmartLifecycle); `RetentionPurgeSchedule`
  now extends it. `Ops.WALLET_DENIED = WALLET_OPS_ONLY`, `FundingResource`, `FundingPolicies`,
  `Action.CANCEL_STALE_FUNDING`, `FundingPoliciesTest`; StaffRole javadoc lists stale-Funding cancels.
- S-38.15: `ledger/domain/LedgerDiscrepancyKind` (jOOQ enum mapping added), `ledger/persistence/
  LedgerDiscrepancyRepository` (three INSERT…SELECT ON CONFLICT DO NOTHING checks, S-11.11's three),
  `ledger/usecase/ReconcileLedger`, `ledger/schedule/LedgerSchedules` (hourly, `flowpay.ledger.
  reconciliation.interval`), `ledger/metrics/LedgerDiscrepancyMetrics` (gauge
  `flowpay.ledger.discrepancies.open{kind}`). Test `ReconcileLedgerTest`.
- S-38.34: `Funding.STALE_AFTER` (1h) + `isStale(now)` (strict); `FundingRepository.countPendingOpenedBefore`;
  `funding/metrics/StaleFundingMetrics` (gauge `flowpay.funding.pending.stale`); `CancelStaleFunding`
  (ops policy, reuses `CancelFunding`, repeat = 200, not stale/settled = 409 `WALLET_FUNDING_NOT_STALE`);
  `FundingOpsController` `POST /v1/ops/fundings/{id}/cancel`; `WalletOps` gate bean. Tests
  `StaleFundingMetricsTest`, `CancelStaleFundingAcceptanceTest`.
  Consequence to log: payment-service's Top-up row is not told of an ops cancel (stays as its dead
  workflow left it).
- Docs: CONTEXT.md (Disputed account, stale Pending Funding, Ledger discrepancy); Bruno
  `onboarding/03-my-wallet.bru` + `folder.bru` show 409 `WALLET_NOT_PROVISIONED`; schema.md handling of
  `uq_dispute_hold_funding`.

Remaining: step 12 (full `./gradlew check`, then e2e); step 13 (I-41 entry + changelog, S-37.14 entry,
S-38.34 ops correction, consequences listed in the session summary: Timestamps.stored, SettledFundings,
OpenFunding currency-mismatch retried, totals own status rules, TestLedger, recipient-tier optimisation
dropped, second dispute = DISPUTE_HOLD_MISMATCH, ActivityPage.merge guard, Reason.code(), ArchUnit jooq
exclusion + ownPersistenceOnly; commit with explicit paths, never `bruno/collection.bru`, no Claude
trailer; push branch + notes; update memory walkthrough-order).
