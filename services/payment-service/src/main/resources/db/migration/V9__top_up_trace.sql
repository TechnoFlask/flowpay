-- M3 (#56): the trace a Top-up started in, so Stripe's webhook, which arrives with a trace of its
-- own, can link back to it (S-25.2, S-25.3). Telemetry, not a fact about the Top-up: kept out of
-- top_up, and nothing decides anything by it. Constraint categories (ADR-0007) are listed in
-- services/payment-service/docs/schema.md.

CREATE TABLE top_up_trace (
    top_up_id   uuid NOT NULL,
    -- W3C Trace Context: version-traceid-spanid-flags, of the request that created the Top-up.
    traceparent text NOT NULL,

    CONSTRAINT pk_top_up_trace PRIMARY KEY (top_up_id),
    CONSTRAINT fk_top_up_trace_top_up FOREIGN KEY (top_up_id) REFERENCES top_up (id),
    CONSTRAINT ck_top_up_trace_traceparent CHECK (
        traceparent ~ '^00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}$')
);

-- GRANTs: written once with the Top-up, read by the webhook; never updated.
GRANT SELECT, INSERT ON top_up_trace TO payment_app;
