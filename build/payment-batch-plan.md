# Payment walkthrough batch: build plan (S-30, S-39)

Written 2026-12-24, so the build can resume from here alone. The decisions are in `decision-log.md`,
sections **S-30** and **S-39** (S-39.1 to S-39.18, P-1 to P-3, and each "applied" list).

## Ground rules

- **Where:** worktree `/Users/technoflask/Projects/flowpay/payment-build`, branch
  `m4/payment-walkthrough`, stacked on `m4/wallet-walkthrough` (8b05903). A separate worktree because
  the main checkout holds the user's own uncommitted edits (IDE fixes in seven payment-service files,
  and `bruno/collection.bru`). Never touch those.
- **Commits:** no Claude attribution; no S-/I- ids or mention of the decision log. Explicit paths.
- **Files:** Write/Edit for source, never Bash rewrites. Moves with `git mv`.
- **Tests after every step:** `~/.claude/hooks/run-filtered.sh ./gradlew :services:payment-service:check`.
  At the end: full `./gradlew check`, then e2e.
- **Migrations:** one new `V11__…`; never edit V1 to V10.

## Order

1. **Moves and tidying:** `PaymentConstraints` → `payment.persistence` (P-1); package-info (S-39.1);
   Lombok (P-3); `stripe` split (S-39.4); `Clock` → `payment.shared`; `TopUpTracing` → `topup.tracing`;
   `TopUpProperties` + configuration → `topup` root; `DeadMansSwitch` → `reconciliation.metrics`;
   `ReconciliationProperties` + configuration → `reconciliation` root; `TopUpOpsController`.
2. **Domain, persistence, migration:** `TopUpState` order + `isAtOrAfter` (S-39.14); V11 (`updated_at`
   indexes, `settled_by`, `settlement_reference`, grants); jOOQ converters (P-2); changed-that-day
   queries (S-39.7).
3. **Workflow:** S-39.9, .10, .11, .15, .18; S-30.1, .2, .3; a "this step breaks" test per activity (S-30.4).
4. **Recover, settlement, webhooks:** S-39.12, .13, .14, .16, .17; S-39.2, .3; wire strings.
5. **Reconciliation:** S-39.5, .6, .7, .8; a Top-up stuck at PAID is flagged (S-30.4).
6. **Docs:** CONTEXT.md, docs/schema.md, Bruno requests.
7. **Verify, review, fix, commit, push; log as I-42.**

## Progress

- 2026-12-24: worktree and plan made.
- 2026-12-24: every step built and reviewed; the record is I-42 in `decision-log.md`.
