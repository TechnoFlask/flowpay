# KYC: M1 schema

Designed in the #6 schema session (2026-11-05) from [m1-features.md](m1-features.md). The migration is [V1__kyc_application.sql](../src/main/resources/db/migration/V1__kyc_application.sql).

| Table | Holds |
|---|---|
| `kyc_application` | The decision record: status, Rejection Reason, timestamps, PAN HMAC and its key id. Kept for good. |
| `kyc_evidence` | The identity details (PAN, legal name, date of birth) as one encrypted blob with its key id. One row per application; purging evidence deletes the row. |
| `outbox` | Events, inserted and deleted in the same transaction (ADR-0002). Payloads never carry PII. |
| `inbox` | Processed events, keyed by `(consumer_group, event_id)`. Rows are kept at least as long as the topics' retention. |

## Constraint registry (ADR-0007)

Only client input that reaches the database can be a Validation gap. In KYC none does in a form the database can check: `customer_id` comes from the token, `pan_hmac` is computed, and the identity details are encrypted. Input validation is therefore Java's alone.

| Constraint | Category | Fires when | Handling |
|---|---|---|---|
| `uq_kyc_application_open_customer` | Expected | Two submissions by one Customer race | 409 `KYC_APPLICATION_OPEN` |
| `uq_kyc_application_verified_pan` | Expected | The PAN is already Verified on another application | Application ends Rejected, `DUPLICATE_PAN` |
| `pk_inbox` | Expected | An event is redelivered | Skip it |
| `pk_kyc_application` | Invariant breach | The app reused an id | 500, alert |
| `pk_kyc_evidence` | Invariant breach | A second evidence row for one application | 500, alert |
| `pk_outbox` | Invariant breach | The app reused an event id | 500, alert |
| `ck_kyc_application_status` | Invariant breach | The app wrote an unknown status | 500, alert |
| `ck_kyc_application_rejection_reason_code` | Invariant breach | The app wrote an unknown Rejection Reason | 500, alert |
| `ck_kyc_application_rejection_reason` | Invariant breach | Rejection Reason set without Rejected, or missing on Rejected | 500, alert |
| `ck_kyc_application_decided_at` | Invariant breach | `decided_at` out of step with the status | 500, alert |
| `ck_outbox_event_version` | Invariant breach | An event version below 1 | 500, alert |
| `fk_kyc_evidence_application` | Invariant breach | Evidence for a missing application | 500, alert |
| `trg_kyc_application_terminal` | Invariant breach | An update to a Verified or Rejected application (the app's `WHERE status = 'SUBMITTED'` guard is missing) | 500, alert |

## Grants

| Table | `kyc_app` | `kyc_debezium` |
|---|---|---|
| `kyc_application` | SELECT, INSERT, UPDATE (`status`, `rejection_reason`, `decided_at`) | — |
| `kyc_evidence` | SELECT, INSERT | — |
| `outbox` | SELECT, INSERT, DELETE | SELECT |
| `inbox` | SELECT, INSERT, DELETE | — |

The migration creates the publication `kyc_outbox` (inserts only). Debezium creates its replication slot itself; a slot created by a migration would retain WAL before any connector drains it.

## Deferred

The purge marker and its protection, evidence `DELETE` for the app, and encryption key granularity: see [m1-features.md](m1-features.md#deferred).
