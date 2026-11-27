# Raw findings (working file, 2026-11-27): condensed per slice, before ranking

## wallet-service (reviewer done; I verified H1 and M1)
- H1 [verified by me] The ledger reconciliation job, `ledger_discrepancy` writer, metric and Grafana alert don't exist. Only the V3 table, grants, schema.md and WalletConstraints refer to them.
- M1 [verified by me] `FundingRepository.pendingTotal` scans all of a wallet's Fundings (index `ix_funding_wallet (wallet_id, created_at, id)` only), under the whole-wallet lock, once per incoming Transfer. Fix: partial index WHERE status='PENDING' INCLUDE amount, with an inlined literal.
- M2 PENDING Fundings never expire, and wallet-service has no sweeper or ops cancel. An orphaned workflow reserves Balance Cap room forever.
- M3 V3/V5 assume an empty DB (wallet.status NOT NULL with no default; V5 has no DISPUTED-account backfill). Fine if the first deploy runs V1..V7 on an empty DB; decide before the first deploy.
- M4 No real-env profile; `docker` profile vs LocalLimitsGuard (`local | e2e`) conflict (latent); no Hikari/Temporal worker/shutdown tuning (pool 10); JWT issuer hard-coded in flowpay-platform.yml:13; tracing sampling 1.0.
- M5 OpenFunding inlines the rule ladder (ADR-0005 deviation); should be FundingChecks like TransferChecks; two doors to the same sums (repo direct vs ports); FundingRepository Javadoc contradicts itself.
- M6 transfer/persistence/TransferParties joins the `wallet` table (ADR-0005:9); ArchitectureTest has no rule for it.
- M7 The Transfer note (free text) is in the TransferCompleted event, though the outbox contract says "never PII".
- L1 The Funding row lock is taken before lock_timeout is set (FundWallet, CancelFunding).
- L2 GET /wallets/me reads are not in one snapshot (needs REPEATABLE READ).
- L3 Adapters map any IllegalArgumentException (incl. invariant bugs) to non-retryable INVALID_*_REQUEST.
- L4 GetFunding is unscoped and has no policy (ADR-0010).
- L5 No bound on the total of disputes per Funding.
- L6 Doc drift: CONTEXT.md still has Pots/Goals and a Handle change; ADR-0001 still mentions a dev funding trigger; schema.md funding statuses.
- L7 Transfer Maximum is checked before sender status (a FROZEN sender gets the wrong reason); handle-existence oracle (404); ProvisionWallet has no txn guard.
- L8 Test gaps: dispute hold vs concurrent transfer/funding, lock timeout, migrations over a populated DB, two disputes per funding, GetMyWallet consistency.
- NITs: nested calls/inline switches in adapters, unused catch binding, KycEventListener hand-written ctor, Clock bean in a feature pkg, WalletProblems reuses a Temporal contract constant, forwarding wrapper, duplicated failure() helpers.
- Held up under attack (wallet): double-entry, lock order, limit check-then-act, funding state machine, idempotency, dispute math, Money scale, outbox txn, constraint registry, activity snapshot.

## payment-service web/Stripe (reviewer done; I verified H1)
- H1 [verified by me] client_secret travels as an activity result and as StartOutcome (the Update result), so it is in Temporal history. CONTEXT.md:76 and schema.md:9 say "never stored". There is no PayloadCodec. Needs a decision (fetch on demand from Stripe / codec / amend the docs).
- M1 A Temporal outage on POST /v1/top-ups gives 500, not 503 (TemporalTopUpSaga:96-103; TopUpExceptionHandler has no Unavailable mapping).
- M2 GET /v1/top-ups/{id} turns a Temporal query failure into clientSecret null (looks like "nothing to pay"); no query timeout; every poll is a workflow Query.
- M3 Unauthenticated webhooks buffer the whole body as a String with no size cap; every refusal is logged at warn (log flooding).
- M4 Missing Stripe secrets: start-up succeeds (warn only), then everything FAILs at runtime. Fail fast outside tests.
- M5 Manual settlement has no durable who/when/reference (logs only).
- M6 POST blocks a Tomcat thread up to 10 s (start-wait); no rate limit per customer, so the pool can starve the webhooks.
- M7 Test gaps: deserializeUnsafe (real API-version mismatch), NotConfigured, Unavailable->503, non-ASCII payload, valid-signature-but-unparseable, same-key POST race.
- M8 No prod profile; no Temporal TLS/auth; Hikari default 10 shared by web, worker and purge; no payment container in compose.
- L1 GetTopUp unscoped / no Action (ADR-0010). L2 payment_event outcome ON CONFLICT DO NOTHING goes stale after a "resend". L3 a late duplicate succeeded event past FUNDED raises a false CONTRADICTS page. L4 double re-read in afterTheWorkflow. L5 the StripeProperties record's toString prints secrets. L6 Stripe connect+read 11 s > activity start-to-close 10 s. L7 signature checked over a re-encoded String, not raw bytes. L8 no top-up maximum (an oversize amount becomes FAILED + 500). L9 switches on calls (StartTopUp:88, ManualSettlementController:36, RefundRetryController:36, StripePaymentGateway:183/204, StripeStatement:155); inline 409 problems in ops controllers; 4 duplicate 503 mappers, 2 duplicate webhook controllers/security chains. L10 dispute uses topup.persistence directly; ArchitectureTest ownTableOnly misses top_up_trace. L11 tracing insert on the request path. L12 no index on payment_event(payment_intent_id); payment_event has no retention; ck_payment_event_id is INVARIANT_BREACH for external input. L13 schema.md lacks V10 (outbox); V1 comment says "no outbox".
- NIT: two classes bind flowpay.top-ups; Clock bean in topup config; dispute webhook spans not linked; unused catch vars; apiBase overridable.

## libs (reviewer done; I verified H2 and the redrive claim)
- H1 #71: one flat ~15 s retry for every failure; a DB outage dead-letters healthy events; redrive appends to the tail, so per-aggregate order breaks. NOTE [verified by me]: infra/kafka/redrive-dlt.sh + RedriveDlt.java EXIST (since a67f1e4), but issue #71 says "there is no tool to do it". The issue text or the tool's adequacy needs reconciling.
- H2 DOWNGRADED [verified by me]: the rebuild procedure in reporting schema.md:59-66 correctly says to delete the group's inbox rows first, and the e2e test does it. ADR-0014:21 and reporting CONTEXT.md:12 still say only "reset offsets": doc drift (LOW/MED).
- H3 flowpay-platform.yml hard-codes the localhost issuer, compose Kafka hosts and sampling 1.0; services can't override it in application.yml; OTLP only in local/docker; no prod profile.
- M1 INVARIANT_BREACH and deadlocks are logged without the Alerts.ALERT marker; no Grafana alert rules at all (ADR-0006/0007 promise alerts).
- M2 Problems uses HttpStatus.name() for generic codes (contradicts ADR-0012 HTTP_<status>; Spring renames break the contract).
- M3 DB connection failure / pool timeout on HTTP gives 500 INTERNAL_ERROR at ERROR level, not 503.
- M4 RetentionPurge: a session advisory lock pins conn A plus conn B for the deletes (up to 6 conns of 10); session locks break under PgBouncer transaction pooling.
- M5 aggregateType is unchecked and picks the topic; topics aren't auto-created, so a typo stalls Debezium and WAL piles up.
- M6 TransferCompleted.note is PII (same as wallet M7).
- M7 Contract records have no validation, so validator.validate is a no-op for contract-bound listeners (KycVerified{} gives an NPE, retry, DLT).
- M8 ArchitectureRules allowEmptyShould (vacuous on a renamed package), no layer-direction rules, no tests.
- M9 ReplicationSlotLag uses confirmed_flush_lsn not restart_lsn; a missing slot gives NaN; a DB query per scrape.
- L1 a JSON null payload stalls 15 s. L2 header exception echoes an untrusted value. L3 consumer-group names unchecked. L4 attempts=0 unvalidated. L5 Outbox uses randomUUID, not UuidV7; short cast. L6 Money accepts 1E+999999999 (CPU blowup; inputs are regex-guarded today). L7 ADR-0004 compareTo wording vs equals. L8 magic strings (ce_* headers, purge table names, ROLE_, problem codes). L9 Authorizer switch on a call; EventDispatcher hand-written ctors. L10 PlatformAutoConfiguration does 7 jobs; EventDispatcher mixes 5. L11 body capture has no size cap. L12 jsonb \u0000 in a note gives 500. L13 dead code: RequestHash.canonical(JsonNode), Environment.clientIp unused (PII), RootSpans instantiated twice. L14 authz audit is logs only. L15 pre-servlet errors not problem+json. L16 ADR-0009 role list lacks admin.
- Fine: inbox/outbox txn, retention windows, @Idempotent, JWT sub check, Money arithmetic.
