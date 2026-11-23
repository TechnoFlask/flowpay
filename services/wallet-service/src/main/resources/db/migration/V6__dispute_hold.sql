-- M3 (#54): a dispute hold. When a Customer disputes a funded top-up, payment-service's Dispute
-- workflow asks wallet-service to hold the disputed money: it moves from the Main Balance to the
-- Wallet's Disputed account, then back on a win (released) or to Funding Clearing on a loss
-- (forfeited). One row per Stripe dispute, keyed by its id, so a retried hold, release or forfeit
-- finds the row instead of moving money twice. Agreed in the #54 design session; constraint
-- categories (ADR-0007) are listed in services/wallet-service/docs/schema.md.

-- A Funding is matched by id, Wallet and currency together, so a hold can only name the Wallet and
-- currency its top-up actually funded.
ALTER TABLE funding
    ADD CONSTRAINT uq_funding_id_wallet_currency UNIQUE (id, wallet_id, currency);

CREATE TABLE dispute_hold (
    -- Stripe's dispute id: opaque, never checked by prefix.
    dispute_id                  text        NOT NULL,
    -- The disputed top-up's Funding (its id is the top-up id); it must be Completed when the hold
    -- is placed, which the app checks.
    funding_id                  uuid        NOT NULL,
    wallet_id                   uuid        NOT NULL,
    currency                    text        NOT NULL,
    -- What Stripe took back, never more than the Funding (checked by the app; it is another row).
    disputed_amount             numeric     NOT NULL,
    -- min(disputed_amount, Main Balance) when the hold ran, under the Wallet lock. Fixed for good:
    -- a hold never grows. Zero when the Customer had already spent it all; the row is kept anyway,
    -- so a retried hold finds it and does not measure again.
    held_amount                 numeric     NOT NULL,
    status                      text        NOT NULL,
    -- The Journal Entry that moved held_amount in, and the one that moved it out. A zero amount moves
    -- nothing (a Posting is never zero), so both are null exactly when held_amount is zero.
    hold_journal_entry_id       uuid,
    resolution_journal_entry_id uuid,
    held_at                     timestamptz NOT NULL,
    resolved_at                 timestamptz,
    CONSTRAINT pk_dispute_hold PRIMARY KEY (dispute_id),
    CONSTRAINT ck_dispute_hold_dispute_id CHECK (length(dispute_id) BETWEEN 1 AND 255),
    CONSTRAINT ck_dispute_hold_currency CHECK (currency IN ('INR')),
    CONSTRAINT ck_dispute_hold_amount_scale CHECK (CASE currency
        WHEN 'INR' THEN scale(disputed_amount) <= 2 AND scale(held_amount) <= 2 ELSE false END),
    CONSTRAINT ck_dispute_hold_disputed_positive CHECK (disputed_amount > 0),
    CONSTRAINT ck_dispute_hold_held_range CHECK (held_amount >= 0 AND held_amount <= disputed_amount),
    CONSTRAINT ck_dispute_hold_status CHECK (status IN ('HELD', 'RELEASED', 'FORFEITED')),
    CONSTRAINT ck_dispute_hold_hold_entry CHECK ((held_amount = 0) = (hold_journal_entry_id IS NULL)),
    -- Held ⇔ unresolved; resolved ⇔ a time, and money moved back out exactly when some came in.
    CONSTRAINT ck_dispute_hold_resolution CHECK (
        (status = 'HELD' AND resolved_at IS NULL AND resolution_journal_entry_id IS NULL) OR
        (status IN ('RELEASED', 'FORFEITED') AND resolved_at IS NOT NULL
            AND (held_amount = 0) = (resolution_journal_entry_id IS NULL))),
    CONSTRAINT uq_dispute_hold_hold_entry UNIQUE (hold_journal_entry_id),
    CONSTRAINT uq_dispute_hold_resolution_entry UNIQUE (resolution_journal_entry_id),
    CONSTRAINT fk_dispute_hold_funding FOREIGN KEY (funding_id, wallet_id, currency)
        REFERENCES funding (id, wallet_id, currency),
    CONSTRAINT fk_dispute_hold_wallet FOREIGN KEY (wallet_id) REFERENCES wallet (id),
    CONSTRAINT fk_dispute_hold_hold_entry
        FOREIGN KEY (hold_journal_entry_id) REFERENCES journal_entry (id),
    CONSTRAINT fk_dispute_hold_resolution_entry
        FOREIGN KEY (resolution_journal_entry_id) REFERENCES journal_entry (id)
);

-- A hold is inserted once and resolved once, out of HELD; the guard is `WHERE status = 'HELD'` in
-- the app. Only the resolution columns: what was disputed and held stays immutable.
GRANT SELECT, INSERT ON dispute_hold TO wallet_app;
GRANT UPDATE (status, resolution_journal_entry_id, resolved_at) ON dispute_hold TO wallet_app;
