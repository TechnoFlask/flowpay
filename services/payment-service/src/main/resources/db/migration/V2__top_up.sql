-- M3 (#51): the Top-up, payment-service's record of a card top-up (S-19). The workflow whose id is
-- the Top-up's id moves it through its states; the request handler only inserts it. Constraint
-- categories (ADR-0007) are listed in services/payment-service/docs/schema.md.

CREATE TABLE top_up (
    -- uuidv7 from the app (I-2); also the Temporal workflow id and wallet-service's Funding id
    -- (S-18.8). No default, so an insert that forgets it fails.
    id                uuid        NOT NULL,
    -- The Customer who started it: the JWT's sub. Only they may read it.
    customer_id       uuid        NOT NULL,
    -- The client's Idempotency-Key. With customer_id it is what recognises a repeated POST (S-19.2):
    -- a unique insert, not a lookup, so two racing requests can't both win.
    idempotency_key   text        NOT NULL,
    amount            numeric     NOT NULL,
    currency          text        NOT NULL,
    state             text        NOT NULL,
    -- Why Open Funding refused it: wallet-service's decline code (WALLET_*), kept as wallet-service
    -- sent it. payment-service does not own that list, so it checks the format only.
    refusal_reason    text,
    -- Stripe's PaymentIntent id (pi_...), set when the Top-up starts awaiting payment. Unique:
    -- Stripe's refund and dispute events are routed to their Top-up by it (S-16.12).
    payment_intent_id text,
    created_at        timestamptz NOT NULL,
    updated_at        timestamptz NOT NULL,

    CONSTRAINT pk_top_up PRIMARY KEY (id),
    CONSTRAINT uq_top_up_idempotency_key UNIQUE (customer_id, idempotency_key),
    CONSTRAINT uq_top_up_payment_intent UNIQUE (payment_intent_id),
    -- Same as IdempotencyProblems.KEY_FORMAT: 1 to 255 printable ASCII characters, no spaces.
    CONSTRAINT ck_top_up_idempotency_key CHECK (idempotency_key ~ '^[\x21-\x7E]{1,255}$'),
    -- Same list and scales as libs/money's Currency, like every ck_*_currency (its documented rule).
    CONSTRAINT ck_top_up_currency CHECK (currency IN ('INR')),
    -- Positive, in the currency's scale. The ₹100 minimum (S-16.16) is a business rule that lives
    -- once, in TopUp.minimumFor, not copied here (row 0.29).
    CONSTRAINT ck_top_up_amount CHECK (CASE currency
        WHEN 'INR' THEN amount > 0 AND scale(amount) <= 2
        ELSE false END),
    -- #51's and #52's states; REFUNDING, REFUNDED and REFUND_FAILED arrive with #53.
    CONSTRAINT ck_top_up_state CHECK (state IN (
        'CREATED', 'REFUSED', 'FAILED', 'AWAITING_PAYMENT', 'PAID', 'FUNDED', 'CANCELLED')),
    -- Refused ⇔ a reason.
    CONSTRAINT ck_top_up_refusal CHECK (
        (state = 'REFUSED') = (refusal_reason IS NOT NULL)),
    CONSTRAINT ck_top_up_refusal_reason CHECK (refusal_reason ~ '^[A-Z][A-Z0-9]*(_[A-Z0-9]+)*$'),
    -- A PaymentIntent exists from AWAITING_PAYMENT on, and never before (nor on a Top-up that
    -- FAILED to create one).
    CONSTRAINT ck_top_up_payment_intent CHECK (
        (state IN ('AWAITING_PAYMENT', 'PAID', 'FUNDED', 'CANCELLED'))
            = (payment_intent_id IS NOT NULL)),
    CONSTRAINT ck_top_up_payment_intent_id CHECK (payment_intent_id ~ '^pi_[A-Za-z0-9]+$')
);

-- GRANTs: the request handler inserts and reads; the workflow's activities move the state. Only
-- the columns a transition writes: who, how much and which key stay immutable. UPDATE is also what
-- a guarded UPDATE ... WHERE state = :from needs.
GRANT SELECT, INSERT ON top_up TO payment_app;
GRANT UPDATE (state, refusal_reason, payment_intent_id, updated_at) ON top_up TO payment_app;
