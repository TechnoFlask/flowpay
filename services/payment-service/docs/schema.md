# Payment: schema

## M3: Top-ups (#51)

Designed in the #51 session (S-19). The migration is [V2__top_up.sql](../src/main/resources/db/migration/V2__top_up.sql).

| Table | Holds |
|---|---|
| `top_up` | One row per card top-up: who (`customer_id`), how much, the client's `idempotency_key`, its `state`, the refusal reason or Stripe's `payment_intent_id`. The `client_secret` is never stored (S-19.8). |

The request handler inserts the row (CREATED); the workflow's activities move it, one guarded update per transition (`WHERE state = :from`). States: CREATED → REFUSED | FAILED | AWAITING_PAYMENT; AWAITING_PAYMENT → PAID | CANCELLED; PAID → FUNDED | REFUNDING | REFUND_NEEDS_ATTENTION; REFUNDING → REFUNDED | REFUND_FAILED | DISPUTED | REFUND_NEEDS_ATTENTION; REFUND_NEEDS_ATTENTION → REFUNDING | REFUNDED_MANUALLY; REFUNDED → REFUND_FAILED; REFUND_FAILED → REFUNDED_MANUALLY. FAILED and CANCELLED came with #52 (S-20.5, S-20.7); the refund states with #53 (S-21, S-21.14).

A CREATED row whose workflow never started (the process died between the insert and the start, and the client never retried) stays as it is: no Funding, no charge, nobody can see it (S-19.3).

## M3: Refunds (#53)

Designed in the #53 session (S-21). The migration is [V4__refund.sql](../src/main/resources/db/migration/V4__refund.sql).

- `refusal_reason` is renamed `wallet_decline_reason`: Wallet's decline code whenever Wallet said no, before the charge (REFUSED) or after it (the refund states).
- `refund_id`: Stripe's Refund (`re_…`), written with the refund's outcome. Required on REFUNDED; REFUND_FAILED may lack it (Stripe refused to create one).
- Two writers move a Top-up besides the workflow: the webhook moves REFUNDED → REFUND_FAILED for a `refund.failed` after the workflow closed (S-21.10), and the `ops` endpoint moves REFUND_FAILED → REFUNDED_MANUALLY (S-21.9). Both use the same guarded update.
- `payment_event.outcome` gains `REFUND_FAILED_LATE`.
- [V5__refund_needs_attention.sql](../src/main/resources/db/migration/V5__refund_needs_attention.sql) adds REFUND_NEEDS_ATTENTION (S-21.14): a refund that broke, held by its workflow for an operator. It has a decline reason and a PaymentIntent, and no refund id. Its workflow is still open, so only the workflow moves it, also when `ops` decides: the endpoints send the decision as a Temporal Update. The constraint names are unchanged.

## M3: Stripe events (#52)

Designed in the #52 session (S-20). The migration is [V3__payment_event.sql](../src/main/resources/db/migration/V3__payment_event.sql).

| Table | Holds |
|---|---|
| `payment_event` | One row per Stripe webhook answered 200: Stripe's `evt_` id, its type, the `pi_` and Top-up it names, and what we did with it (`outcome`). Written after the event is handled; an audit trail, never a deduplication gate (S-16.11, S-20.8). |

## M3: Disputes (#54)

Designed in the #54 session (S-22). The migration is [V6__dispute.sql](../src/main/resources/db/migration/V6__dispute.sql).

| Table | Holds |
|---|---|
| `dispute` | One row per Stripe dispute on a Top-up's charge, keyed by Stripe's dispute id (opaque, never checked by prefix): its `pi_` and Top-up, the disputed `amount`, Stripe's `reason` and `evidence_due_by`, the `shortfall`, our `status`, and when it opened and closed. A dispute that names no Top-up of ours has no row. |

- Statuses: INQUIRY → OPEN | DROPPED; OPEN → WON | LOST; LOST → WON (a late win, which moves no money). Our own set, mapped from Stripe's ten by the Stripe adapter.
- The row says how far the money has got, so a run that starts fresh knows what is left: `shortfall` is null until the hold has run, then disputed minus held (zero when everything was held); WON and LOST are written after their release or forfeit, so a row is never inserted LOST.
- `fk_dispute_top_up` points at `(id, payment_intent_id, currency)` on `top_up`, so a dispute can't name one Top-up and another's PaymentIntent or currency. `uq_top_up_id_payment_intent_currency` exists only to be that key's target.
- Every write is guarded: the insert by `ON CONFLICT DO NOTHING`, a status change by `WHERE status = :from`, the shortfall by `WHERE shortfall IS NULL`.
- Dispute events come on their own webhook endpoint (`/webhooks/stripe/disputes`, its own signing secret) and are logged in `payment_event` like the rest. [V7__dispute_webhook.sql](../src/main/resources/db/migration/V7__dispute_webhook.sql) adds two outcomes: `MISROUTED` (an event ticked on the wrong endpoint in Stripe's dashboard; each endpoint alerts on the other's types) and `UNKNOWN_STATUS` (a dispute status the mapping doesn't know; alerted, never guessed).

## M3: Reconciliation (#55)

Designed in the #55 session (S-24). The migration is [V8__reconciliation.sql](../src/main/resources/db/migration/V8__reconciliation.sql).

| Table | Holds |
|---|---|
| `reconciliation_run` | One row per run of a day: the India calendar `day`, its `look` (FIRST or SECOND), when it started and finished, and its counts. Finished means the whole day was compared and its findings cleared; the newest finished day feeds the dead man's switch metric. |
| `reconciliation_fee` | Stripe's fees on the lines a run read, per balance currency, in minor units. Information only (S-24.5). |
| `reconciliation_finding` | One row per disagreement, keyed by `(day, reference, kind)`: what each side says, whether it is only `in_flight`, its `status`, and the run that last saw it. |

- A run upserts each finding it sees (`ON CONFLICT DO UPDATE`): the detail and `last_run_id` are refreshed, a CLEARED one is OPEN again, a RESOLVED one stays RESOLVED. At the end, in one transaction, it marks CLEARED the day's OPEN findings with another `last_run_id`, then finishes the run. A run that dies before the end clears nothing.
- RESOLVED (with `resolved_at` and `resolution`) is written by a human, by hand: `payment_app` has no grant for those columns.
- `ix_top_up_created_at` and `ix_dispute_opened_at` serve the us → Stripe pass, which walks a day's Top-ups and Disputes in keyset pages by id.

## M3: Top-up traces (#56)

Designed in the #56 session (S-25). The migration is [V9__top_up_trace.sql](../src/main/resources/db/migration/V9__top_up_trace.sql).

| Table | Holds |
|---|---|
| `top_up_trace` | The W3C `traceparent` of the request that created each Top-up, so a Stripe webhook, which arrives with its own trace, can link its span back (S-25.2). Telemetry, kept out of `top_up` (S-25.3); nothing decides anything by it. |

## M4: Settlement evidence, and the nightly check of changed records

The migration is [V11__settlement_and_changed_records.sql](../src/main/resources/db/migration/V11__settlement_and_changed_records.sql).

- `top_up.settled_by` and `settlement_reference`: who recorded a manual settlement (the operator's id, from their token) and the payment's own reference, such as the bank transfer's. Both are set exactly when the state is REFUNDED_MANUALLY, in the same guarded update; `updated_at` says when. The Customer isn't shown them. `ck_top_up_settlement` is NOT VALID: a Top-up settled before the columns existed has neither.
- `ix_top_up_updated_at` and `ix_dispute_updated_at` serve the us → Stripe pass, which reads the records created *or changed* in a day. Every state change stamps `updated_at`.
- `reconciliation_finding.kind` gains `CHARGE_NOT_FUNDED`: the card was charged and the Top-up is still PAID.
- `payment_event.outcome` gains `UNREADABLE`: an event of a type we handle that carries some other object. Alerted and answered 200, since Stripe would resend the same event.

## Constraint registry (ADR-0007)

Registered in `PaymentConstraints`.

| Constraint | Category | Fires when | Handling |
|---|---|---|---|
| `uq_top_up_idempotency_key` | Expected | A Customer repeats a request with the same key, or two race | `ON CONFLICT ON CONSTRAINT uq_top_up_idempotency_key DO NOTHING`; 0 rows means load the existing Top-up (S-19.2) |
| `ck_top_up_idempotency_key` | Validation gap | A key that isn't 1–255 printable ASCII characters | Java refuses it first: 400 `IDEMPOTENCY_KEY_INVALID` |
| `ck_top_up_amount` | Validation gap | Not positive, or more than 2 decimals | Java refuses it first: 422 `VALIDATION_FAILED`. The ₹100 minimum is not a CHECK: it lives once, in `TopUp.minimumFor` (422 `PAYMENT_TOP_UP_BELOW_MINIMUM`) |
| `ck_top_up_currency` | Validation gap | A currency FlowPay doesn't hold | Java refuses it first: 422 `VALIDATION_FAILED` on `currency` |
| `pk_top_up` | Invariant breach | The app reused an id | 500, alert |
| `uq_top_up_payment_intent` | Invariant breach | Two Top-ups with one PaymentIntent | 500, alert: Stripe's idempotency key is the top-up id, so this means a bug |
| `ck_top_up_state` | Invariant breach | A state the schema doesn't know | 500, alert |
| `ck_top_up_wallet_decline` | Invariant breach | REFUSED or a refund state without a reason (the Wallet's, or our `PAYMENT_FUNDING_FAILED`), or a reason on another state | 500, alert |
| `ck_top_up_wallet_decline_reason` | Invariant breach | A reason that isn't an UPPER_SNAKE code | 500, alert |
| `ck_top_up_payment_intent` | Invariant breach | A PaymentIntent before AWAITING_PAYMENT, or none from then on (CANCELLED keeps it); none on FAILED | 500, alert |
| `ck_top_up_payment_intent_id` | Invariant breach | An id that isn't `pi_…` | 500, alert |
| `ck_top_up_refund` | Invariant breach | REFUNDED without a refund id, or a refund id before the refund's outcome | 500, alert |
| `ck_top_up_refund_id` | Invariant breach | An id that isn't `re_…` | 500, alert |
| `ck_top_up_settlement` | Invariant breach | REFUNDED_MANUALLY without who settled it and the payment's reference, or either on another state | 500, alert |
| `ck_top_up_settlement_reference` | Validation gap | A reference that isn't 1–100 characters, or has spaces around it | Java refuses it first: 422 `VALIDATION_FAILED`; it trims the spaces |
| `pk_payment_event` | Expected | Stripe delivers the same event again | `ON CONFLICT DO NOTHING`: the first row stays |
| `ck_payment_event_id` | Invariant breach | An id that isn't `evt_…` (only verified events are written) | 500; Stripe retries |
| `ck_payment_event_outcome` | Invariant breach | An outcome the schema doesn't know | 500; Stripe retries |
| `pk_top_up_trace` | Expected | The same Top-up's trace written again | `ON CONFLICT DO NOTHING`: the first row stays |
| `fk_top_up_trace_top_up` | Invariant breach | A trace for a Top-up that doesn't exist | 500, alert: written right after the Top-up's insert |
| `ck_top_up_trace_traceparent` | Invariant breach | A value that isn't a W3C `traceparent` | 500, alert: the propagator writes it |
| `pk_dispute` | Expected | A dispute recorded again (a retried activity, a second run) | `ON CONFLICT DO NOTHING`: the first row stays |
| `ck_dispute_id` | Validation gap | An id that isn't 1–255 characters | The Dispute refuses it first |
| `ck_dispute_reason` | Validation gap | A reason that isn't 1–255 characters | The Dispute refuses it first |
| `ck_dispute_amount` | Validation gap | Not positive, or more than 2 decimals | The Dispute refuses a non-positive amount first; Stripe's minor units give 2 decimals |
| `ck_dispute_currency` | Validation gap | A currency FlowPay doesn't hold | The Stripe adapter reads only currencies FlowPay holds |
| `fk_dispute_top_up` | Invariant breach | A Top-up that doesn't exist, or another Top-up's PaymentIntent or currency | 500, alert: the Top-up was found by its PaymentIntent |
| `ck_dispute_shortfall` | Invariant breach | Negative, or more than the disputed amount | 500, alert |
| `ck_dispute_status` | Invariant breach | A status the schema doesn't know | 500, alert |
| `ck_dispute_closed` | Invariant breach | WON, LOST or DROPPED without a closing time, or one on an open dispute | 500, alert |
| `ck_dispute_inquiry_shortfall` | Invariant breach | A shortfall on an inquiry, which is never held | 500, alert |
| `uq_top_up_id_payment_intent_currency` | Invariant breach | Never: `id` alone is already unique | 500, alert |
| `pk_reconciliation_run` | Expected | A retried start activity | `ON CONFLICT DO NOTHING` |
| `pk_reconciliation_fee` | Expected | A retried finish activity | `ON CONFLICT DO NOTHING` |
| `pk_reconciliation_finding` | Expected | The same disagreement found again | `ON CONFLICT DO UPDATE`: one row per disagreement (S-24.6) |
| `ck_reconciliation_run_look` | Invariant breach | A look the schema doesn't know | Activity fails; Temporal retries, then the run alerts |
| `ck_reconciliation_run_finished` | Invariant breach | Counts without a finish, or a finish without counts | Activity fails; the run alerts |
| `ck_reconciliation_run_counts` | Invariant breach | A negative count | Activity fails; the run alerts |
| `fk_reconciliation_fee_run` | Invariant breach | Fees for a run that doesn't exist | Activity fails; the run alerts |
| `ck_reconciliation_fee_currency` | Invariant breach | A balance currency that isn't Stripe's 3 lowercase letters | Activity fails; the run alerts |
| `fk_reconciliation_finding_run` | Invariant breach | A finding naming a run that doesn't exist | Activity fails; the run alerts |
| `ck_reconciliation_finding_reference` | Invariant breach | An id that isn't 1–255 characters | Activity fails; the run alerts |
| `ck_reconciliation_finding_kind` | Invariant breach | A kind the schema doesn't know | Activity fails; the run alerts |
| `ck_reconciliation_finding_status` | Invariant breach | A status the schema doesn't know | Activity fails; the run alerts |
| `ck_reconciliation_finding_cleared` | Invariant breach | CLEARED without a time, or a time on another status | Activity fails; the run alerts |
| `ck_reconciliation_finding_resolved` | Invariant breach | RESOLVED without a time and a note, or one on another status | Refused, for the human writing it by hand |

## Grants

| Table | `payment_app` |
|---|---|
| `top_up` | SELECT, INSERT; UPDATE (`state`, `wallet_decline_reason`, `payment_intent_id`, `refund_id`, `settled_by`, `settlement_reference`, `updated_at`) |
| `payment_event` | SELECT, INSERT |
| `top_up_trace` | SELECT, INSERT |
| `dispute` | SELECT, INSERT; UPDATE (`status`, `shortfall`, `closed_at`, `updated_at`) |
| `reconciliation_run` | SELECT, INSERT; UPDATE (`finished_at`, `stripe_lines`, `records_checked`, `open_findings`) |
| `reconciliation_fee` | SELECT, INSERT |
| `reconciliation_finding` | SELECT, INSERT; UPDATE (`in_flight`, `detail`, `status`, `last_run_id`, `cleared_at`, `updated_at`) |
