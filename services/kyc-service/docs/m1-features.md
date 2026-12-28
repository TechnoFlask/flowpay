# KYC: M1 features

The KYC feature set agreed for M1 (from the features design session for issue #6, 2026-10-24). The M1 schema is designed from this document. Issue #9 and #10 remain the source for acceptance criteria; where this document refines them, it says so.

## Customer-triggered

- **Submit a KYC Application** with legal name, date of birth and PAN (a JSON POST, no documents). No phone: the Identity Registry doesn't verify it and nothing in M1 reads it (cut in the #6 schema session; refines #9).
  - Every application that passes the refusal checks below is accepted identically as `Submitted`. No PAN check happens at submission, so the response never reveals whether a PAN exists elsewhere.
  - Each field is checked after normalising it (decided in #9). A broken rule is a 422 `VALIDATION_FAILED` that points at the field and never echoes the value:
    - PAN: trimmed and uppercased, `^[A-Z]{5}[0-9]{4}[A-Z]$`, and the 4th character must be `P`. Only individuals open a personal wallet, not companies or trusts.
    - Date of birth: `yyyy-MM-dd`, a real date, aged 18 to 120 on the date in India. A minor would need a guardian flow, which doesn't exist.
    - Legal name: any script. NFC-normalised, trimmed, inner whitespace collapsed, then 1 to 100 characters and no control characters.
  - Refusals, checked in this order (clients branch on the problem code, not the status; see [ADR-0012](../../../docs/adr/0012-problem-responses-with-upper-snake-codes.md)):

    | Situation | Status | Problem code |
    |---|---|---|
    | Customer already Verified | 409 | `KYC_ALREADY_VERIFIED` |
    | Review Required (and later, Blocked: indistinguishable to the Customer) | 409 | `KYC_REVIEW_REQUIRED` |
    | An application is already open | 409 | `KYC_APPLICATION_OPEN` |
    | In Cooldown | 429 + `Retry-After` (whole seconds, rounded up) and `canResubmitAt` | `KYC_COOLDOWN` |

  - Accepted: 201 with the same body as *Get the current KYC Application*.

- **Get the current KYC Application** (`GET /v1/kyc/applications/current`): the Customer's most recent application, whatever its status, so a client can poll it after submitting. Status only, no PII: `id`, `status`, `submittedAt`, `decidedAt` once decided, `rejection` when Rejected, `reviewRequired`, and `canResubmitAt` during a Cooldown. 404 `NOT_FOUND` if the Customer has never applied.
  - `rejection` has a `code` and its message only if the Rejection Reason is Customer-visible. Otherwise it has no code and the generic message "We couldn't verify your identity." (decided in #9). `DUPLICATE_PAN` is never visible: showing it would reveal that the PAN is Verified for someone else.

There is no edit and no withdrawal: every field is a verification input, so an application is immutable once submitted.

## System-triggered

- **Verify.** kyc-service consumes its own `KycApplicationSubmitted` event (crash-safe via the outbox, unlike an in-process call) and calls the Identity Registry simulator.
  - Outcomes (Verified or Rejected) are **deterministic** rules on the PAN, checked in this order (decided in #10):
    1. Digits `9999`: the registry is always down (a technical failure).
    2. Digits `0000`: Rejected `PAN_INOPERATIVE`.
    3. Last letter `Z`: Rejected `IDENTITY_MISMATCH`.
    4. Anything else: Verified.

    Only **technical failures** (latency, errors) are random and configurable (`flowpay.kyc.identity-registry.simulator`).
  - The registry call runs **outside** the inbox transaction (ADR-0002 amendment). The decision is then written in one short transaction: inbox row, guarded update, outbox.
  - Each call has a 2s timeout and is retried 3 times (backoff 200ms ×2). If it still fails, the application steps aside: it stays `Submitted`, its event is done, and the next event is handled. A technical failure never becomes Rejected.
  - Every 5 minutes a job asks again about each application that has been `Submitted` for 5 minutes or more (`flowpay.kyc.waiting-applications`). After an outage they are all decided without help; if the registry fails for one application only, only that one waits. While any has waited 24 hours or more, one `ALERT` a day says how many and which is the oldest.
  - A redelivered or re-driven event for an application that is already decided is skipped. The inbox covers the same event; the `WHERE status = 'SUBMITTED'` guard covers any other.
- **On Verified**: the PAN must be unique among **Verified** applications only (`uq_kyc_application_verified_pan`). In the verify transaction, the use case first looks for another Verified application with the same PAN HMAC. If there is one, the application ends Rejected with reason `DUPLICATE_PAN`. Otherwise it is Verified and `KycVerified` is published.

  If two verifications race past that check, the index refuses the second. Its transaction rolls back, Kafka retries it, and the retry's check finds the winner. The violation stays an ADR-0007 *Expected* violation, retried rather than raised (decided in #10; this replaces #9's note about a savepoint).
- **On Rejected**: record the Rejection Reason and publish `KycRejected`. If it is the 5th rejection since the last review (in M1: the 5th rejection ever), the Customer becomes Review Required and `KycReviewRequired` is published.
- **Cooldown**: an increasing backoff after each rejection (steps are configuration). It is derived from the rejection count and the time of the latest rejection; nothing is stored for it.
- An application whose event was dead-lettered (evidence that can't be opened, say) also stays `Submitted`, so the same job decides it once the cause is fixed. Re-driving the DLT (#8) works too. The decision time (`verifiedAt`, `rejectedAt`) is when the registry answered, by our clock.

## Rules

- Every application is kept, Rejected ones included, as the audit trail. Only status and outcome change after submission.
- Rejection Reasons are a fixed set of codes, each with a Customer-visible flag and message (for example `PAN_INOPERATIVE` is visible: "link your PAN to Aadhaar"; `IDENTITY_MISMATCH` is not). No free text.
- The rejection cap counts per **Customer**, not per PAN, so switching PANs doesn't reset it.
- Review Required is **derived** (rejections since the latest review ≥ 5). M1 has no per-Customer table. The count-then-insert race is closed by the database-enforced "at most one open application per Customer" rule, so that rule must be a constraint, not only a Java check.
- Data splits into a **decision record** (status, Rejection Reason, timestamps, PAN HMAC and the id of its HMAC key) and **evidence** (PAN, legal name and date of birth, encrypted together, with the id of the encryption key). No evidence or decision record is purged in M1 (only the outbox and inbox are, per ADR-0002), but the schema must allow evidence to be purged without touching the decision record. Intended later policy: Verified evidence kept for the relationship plus 5 years (PMLA/RBI); Rejected evidence purged after a review window (for example 180 days); crypto-shredding by `key_id` is an option.
- **Trust assumption**: the Identity Registry is trusted. In reality a stolen PAN, name and date of birth (often leaked together) could pass; Review Required is the escalation path if that happens.

## Events

Visibility follows [ADR-0011](../../../docs/adr/0011-event-visibility-and-skipping-unhandled-types.md).

Every event is version 1 on topic `flowpay.kyc.application`, keyed by the application id. None carries PII.

| Event | Visibility | Payload | Consumers |
|---|---|---|---|
| `KycApplicationSubmitted` | internal | `{applicationId, customerId}` | kyc-service (triggers verification) |
| `KycVerified` | public, `libs/contracts` | `{customerId, verifiedAt}` | wallet-service, notification-service |
| `KycRejected` | public, `libs/contracts` | `{customerId, rejectedAt}`, **no reason**: `DUPLICATE_PAN` must never leave kyc-service, and the Customer reads what they may see from `GET /current` | notification-service |
| `KycReviewRequired` | internal | `{customerId, applicationId, rejectionCount, reachedAt}`, in the same transaction as the rejection (Review Required is derived, so this is the only record of the moment) | none yet (the hook for the admin flow) |

## Deferred

- Admin review flow: an admin either allows the Customer to retry (and reaches out) or sets **Blocked**, which only a human can do. It arrives with an admin role, an authorization policy (ADR-0010), and an immutable history of admin decisions (who, when, decision, reason). The "since the latest review" count then starts from the latest allow-retry decision.
- Encryption key granularity. M1 uses one key; every row records its key id, so a per-retention-class or per-application key can come later. Shredding one shared key would also destroy Verified evidence that must be kept.
- The purge marker (`evidence_purged_at` on the decision record) and its protection (a deferred constraint trigger, or a purge-only function with `DELETE` revoked from the app). Both arrive with the purge job.
- A metric for the age of the oldest `Submitted` application (deferred in #10: not in its acceptance criteria).
- A circuit breaker on the Identity Registry; it arrives with a real registry.
- Withdrawal (no use case), erasure (DPDP Act; limited by retention law), the purge job, document upload (S3/LocalStack), per-PAN cross-Customer fraud signals using the HMAC, and suspension or revocation of KYC.
