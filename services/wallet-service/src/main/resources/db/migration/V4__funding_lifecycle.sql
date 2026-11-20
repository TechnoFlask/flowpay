-- M3 (#50): Funding becomes PENDING-first. A top-up opens a PENDING Funding, which reserves Funding
-- Limit and Balance Cap headroom, and later completes, is declined or is cancelled. Agreed in the
-- #50 design session; constraint categories (ADR-0007) are listed in
-- services/wallet-service/docs/schema.md.
--
-- Assumes no Funding rows: M2's dev Fundings are wiped, not migrated (docker compose down -v).
-- limit_tier's seeded REGULAR row does exist, so its new columns are filled before NOT NULL.

-- ---------------------------------------------------------------------------------------------
-- Limits: Funding Maximum and Funding Limit
-- ---------------------------------------------------------------------------------------------

ALTER TABLE limit_tier
    -- The largest single top-up.
    ADD COLUMN funding_maximum numeric,
    -- The most a Wallet can be funded over the tier's rolling Limit Window: PENDING and COMPLETED
    -- Fundings count while created_at > now - limit_window.
    ADD COLUMN funding_limit   numeric;

UPDATE limit_tier SET funding_maximum = 50000.00, funding_limit = 100000.00 WHERE tier = 'REGULAR';

ALTER TABLE limit_tier
    ALTER COLUMN funding_maximum SET NOT NULL,
    ALTER COLUMN funding_limit   SET NOT NULL,
    ADD CONSTRAINT ck_limit_tier_funding_positive CHECK (funding_maximum > 0 AND funding_limit > 0),
    ADD CONSTRAINT ck_limit_tier_funding_scale CHECK (CASE currency
        WHEN 'INR' THEN scale(funding_maximum) <= 2 AND scale(funding_limit) <= 2
        ELSE false END),
    -- A single top-up fits in the window, and the window fits under the Balance Cap.
    ADD CONSTRAINT ck_limit_tier_funding_order CHECK (
        funding_maximum <= funding_limit AND funding_limit <= balance_cap);

-- ---------------------------------------------------------------------------------------------
-- Funding: lifecycle
-- ---------------------------------------------------------------------------------------------

-- The id is the top-up id, supplied by payment-service (a uuidv7): it is the idempotency key that
-- makes a retried Open Funding find the row instead of reserving twice. No default, so an insert
-- that forgets it fails.
ALTER TABLE funding ALTER COLUMN id DROP DEFAULT;

-- When the Funding left PENDING (completed, declined or cancelled). Activity still orders by
-- created_at, which never changes; this records when the outcome was reached.
ALTER TABLE funding ADD COLUMN settled_at timestamptz;

ALTER TABLE funding
    DROP CONSTRAINT ck_funding_status,
    DROP CONSTRAINT ck_funding_decline_reason,
    DROP CONSTRAINT ck_funding_outcome,
    DROP CONSTRAINT ck_funding_limit_value;

ALTER TABLE funding
    ADD CONSTRAINT ck_funding_status
        CHECK (status IN ('PENDING', 'COMPLETED', 'DECLINED', 'CANCELLED')),
    ADD CONSTRAINT ck_funding_decline_reason CHECK (decline_reason IN (
        'WALLET_FUNDING_MAXIMUM_EXCEEDED', 'WALLET_FUNDING_LIMIT_EXCEEDED',
        'WALLET_BALANCE_CAP_EXCEEDED', 'WALLET_NOT_OPEN')),
    -- Completed ⇔ a Journal Entry and no reason; Declined ⇔ a reason and no Journal Entry;
    -- Pending and Cancelled ⇔ neither, since no money moved.
    ADD CONSTRAINT ck_funding_outcome CHECK (
        (status = 'COMPLETED' AND journal_entry_id IS NOT NULL AND decline_reason IS NULL) OR
        (status = 'DECLINED'  AND journal_entry_id IS NULL     AND decline_reason IS NOT NULL) OR
        (status IN ('PENDING', 'CANCELLED')
                              AND journal_entry_id IS NULL     AND decline_reason IS NULL)),
    -- The refusing Limit's value, recorded for every Limit decline and nothing else.
    ADD CONSTRAINT ck_funding_limit_value CHECK ((limit_value IS NOT NULL) = coalesce(decline_reason IN (
        'WALLET_FUNDING_MAXIMUM_EXCEEDED', 'WALLET_FUNDING_LIMIT_EXCEEDED',
        'WALLET_BALANCE_CAP_EXCEEDED'), false)),
    -- Only a PENDING Funding is unsettled.
    ADD CONSTRAINT ck_funding_settled_at CHECK ((status = 'PENDING') = (settled_at IS NULL));

-- ---------------------------------------------------------------------------------------------
-- Grants
-- ---------------------------------------------------------------------------------------------

-- A Funding now changes once, from PENDING to its outcome; the guard is `WHERE status = 'PENDING'`
-- in the app. Only these columns: amount, wallet and created_at stay immutable, and the Journal
-- Entry it points at is still insert-only. UPDATE is also what SELECT ... FOR UPDATE requires.
GRANT UPDATE (status, decline_reason, limit_value, journal_entry_id, settled_at) ON funding TO wallet_app;
