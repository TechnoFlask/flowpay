# Payment: schema

## M3: Top-ups (#51)

Designed in the #51 session (S-19). The migration is [V2__top_up.sql](../src/main/resources/db/migration/V2__top_up.sql).

| Table | Holds |
|---|---|
| `top_up` | One row per card top-up: who (`customer_id`), how much, the client's `idempotency_key`, its `state`, the refusal reason or Stripe's `payment_intent_id`. The `client_secret` is never stored (S-19.8). |

The request handler inserts the row (CREATED); the workflow's activities move it, one guarded update per transition (`WHERE state = :from`). States: CREATED → REFUSED | AWAITING_PAYMENT → PAID → FUNDED. CANCELLED (#52) and REFUNDING, REFUNDED, REFUND_FAILED (#53) are added to `ck_top_up_state` by their issues' migrations.

A CREATED row whose workflow never started (the process died between the insert and the start, and the client never retried) stays as it is: no Funding, no charge, nobody can see it (S-19.3).

## Constraint registry (ADR-0007)

Registered in `TopUpConstraints`.

| Constraint | Category | Fires when | Handling |
|---|---|---|---|
| `uq_top_up_idempotency_key` | Expected | A Customer repeats a request with the same key, or two race | `ON CONFLICT ON CONSTRAINT uq_top_up_idempotency_key DO NOTHING`; 0 rows means load the existing Top-up (S-19.2) |
| `ck_top_up_idempotency_key` | Validation gap | A key that isn't 1–255 printable ASCII characters | Java refuses it first: 400 `IDEMPOTENCY_KEY_INVALID` |
| `ck_top_up_amount` | Validation gap | Not positive, or more than 2 decimals | Java refuses it first: 422 `VALIDATION_FAILED`. The ₹100 minimum is not a CHECK: it lives once, in `TopUp.minimumFor` (422 `PAYMENT_TOP_UP_BELOW_MINIMUM`) |
| `ck_top_up_currency` | Validation gap | A currency FlowPay doesn't hold | Java refuses it first: 422 `VALIDATION_FAILED` on `currency` |
| `pk_top_up` | Invariant breach | The app reused an id | 500, alert |
| `uq_top_up_payment_intent` | Invariant breach | Two Top-ups with one PaymentIntent | 500, alert: Stripe's idempotency key is the top-up id, so this means a bug |
| `ck_top_up_state` | Invariant breach | A state the schema doesn't know | 500, alert |
| `ck_top_up_refusal` | Invariant breach | REFUSED without a reason, or a reason on another state | 500, alert |
| `ck_top_up_refusal_reason` | Invariant breach | A reason that isn't an UPPER_SNAKE code | 500, alert |
| `ck_top_up_payment_intent` | Invariant breach | A PaymentIntent before AWAITING_PAYMENT, or none after | 500, alert |
| `ck_top_up_payment_intent_id` | Invariant breach | An id that isn't `pi_…` | 500, alert |

## Grants

| Table | `payment_app` |
|---|---|
| `top_up` | SELECT, INSERT; UPDATE (`state`, `refusal_reason`, `payment_intent_id`, `updated_at`) |
