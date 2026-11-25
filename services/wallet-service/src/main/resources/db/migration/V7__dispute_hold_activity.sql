-- M3 (#54): a dispute hold in the Customer's Activity. A hold that held money is up to two items:
-- the money held, at held_at, and, if the dispute was won, the money released, at resolved_at. Each
-- is paged like every Activity source, by (instant, id) newest first; the id is the Journal Entry
-- that moved the money, since the hold itself is keyed by Stripe's text id. A hold of nothing moved
-- nothing and is not listed, hence the partial indexes.

CREATE INDEX ix_dispute_hold_wallet_held
    ON dispute_hold (wallet_id, held_at, hold_journal_entry_id)
    WHERE held_amount > 0;

CREATE INDEX ix_dispute_hold_wallet_released
    ON dispute_hold (wallet_id, resolved_at, resolution_journal_entry_id)
    WHERE status = 'RELEASED' AND held_amount > 0;
