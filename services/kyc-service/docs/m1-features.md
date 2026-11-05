# KYC: M1 features

The KYC feature set agreed for M1 (from the features design session for issue #6, 2026-10-24). The M1 schema is designed from this document. Issue #9 and #10 remain the source for acceptance criteria; where this document refines them, it says so.

## Customer-triggered

- **Submit a KYC Application** with legal name, date of birth and PAN (a JSON POST, no documents). No phone: the Identity Registry doesn't verify it and nothing in M1 reads it (cut in the #6 schema session; refines #9).
  - Every application that passes the refusal checks below is accepted identically as `Submitted`. No PAN check happens at submission, so the response never reveals whether a PAN exists elsewhere.
  - Refusals (clients branch on the problem code, not the status):

    | Situation | Status | Problem code |
    |---|---|---|
    | Customer already Verified | 409 | `KYC_ALREADY_VERIFIED` |
    | An application is already open | 409 | `KYC_APPLICATION_OPEN` |
    | In Cooldown | 429 + `Retry-After` | `KYC_COOLDOWN` |
    | Review Required (and later, Blocked: indistinguishable to the Customer) | 409 | `KYC_REVIEW_REQUIRED` |

- **Get the current KYC Application**: status only, no PII. A Rejected application shows a Customer-facing message only if its Rejection Reason is marked Customer-visible.

There is no edit and no withdrawal: every field is a verification input, so an application is immutable once submitted.

## System-triggered

- **Verify.** kyc-service consumes its own `KycApplicationSubmitted` event (crash-safe via the outbox, unlike an in-process call) and calls the Identity Registry simulator.
  - Outcomes (Verified or Rejected) are **deterministic** rules on the input (for example a PAN ending in `Z` is rejected). Only **technical failures** (latency, errors) are random and configurable.
  - Timeout, then retry, then DLT. A technical failure never becomes Rejected; the application stays `Submitted`. Redelivery is idempotent through the inbox.
- **On Verified**: the PAN must be unique among **Verified** applications only. A violation at this point is an ADR-0007 *Expected* violation, and the application ends Rejected with reason `DUPLICATE_PAN`. Publish `KycVerified`.
- **On Rejected**: record the Rejection Reason and publish `KycRejected`. If it is the 5th rejection since the last review (in M1: the 5th rejection ever), the Customer becomes Review Required and `KycReviewRequired` is published.
- **Cooldown**: an increasing backoff after each rejection (steps are configuration). It is derived from the rejection count and the time of the latest rejection; nothing is stored for it.
- **Metric**: age of the oldest `Submitted` application. Stuck applications are recovered by re-driving the DLT (#8).

## Rules

- Every application is kept, Rejected ones included, as the audit trail. Only status and outcome change after submission.
- Rejection Reasons are a fixed set of codes, each with a Customer-visible flag and message (for example `PAN_INOPERATIVE` is visible: "link your PAN to Aadhaar"; `IDENTITY_MISMATCH` is not). No free text.
- The rejection cap counts per **Customer**, not per PAN, so switching PANs doesn't reset it.
- Review Required is **derived** (rejections since the latest review ≥ 5). M1 has no per-Customer table. The count-then-insert race is closed by the database-enforced "at most one open application per Customer" rule, so that rule must be a constraint, not only a Java check.
- Data splits into a **decision record** (status, Rejection Reason, timestamps, PAN HMAC and the id of its HMAC key) and **evidence** (PAN, legal name and date of birth, encrypted together, with the id of the encryption key). Nothing is purged in M1, but the schema must allow evidence to be purged without touching the decision record. Intended later policy: Verified evidence kept for the relationship plus 5 years (PMLA/RBI); Rejected evidence purged after a review window (for example 180 days); crypto-shredding by `key_id` is an option.
- **Trust assumption**: the Identity Registry is trusted. In reality a stolen PAN, name and date of birth (often leaked together) could pass; Review Required is the escalation path if that happens.

## Events

Visibility follows [ADR-0011](../../../docs/adr/0011-event-visibility-and-skipping-unhandled-types.md).

| Event | Visibility | Consumers |
|---|---|---|
| `KycApplicationSubmitted` | internal | kyc-service (triggers verification) |
| `KycVerified` | public | wallet-service, notification-service |
| `KycRejected` | public | notification-service |
| `KycReviewRequired` | internal | none yet (the hook for the admin flow) |

## Deferred

- Admin review flow: an admin either allows the Customer to retry (and reaches out) or sets **Blocked**, which only a human can do. It arrives with an admin role, an authorization policy (ADR-0010), and an immutable history of admin decisions (who, when, decision, reason). The "since the latest review" count then starts from the latest allow-retry decision.
- Encryption key granularity. M1 uses one key; every row records its key id, so a per-retention-class or per-application key can come later. Shredding one shared key would also destroy Verified evidence that must be kept.
- The purge marker (`evidence_purged_at` on the decision record) and its protection (a deferred constraint trigger, or a purge-only function with `DELETE` revoked from the app). Both arrive with the purge job.
- Withdrawal (no use case), erasure (DPDP Act; limited by retention law), the purge job, document upload (S3/LocalStack), per-PAN cross-Customer fraud signals using the HMAC, and suspension or revocation of KYC.
