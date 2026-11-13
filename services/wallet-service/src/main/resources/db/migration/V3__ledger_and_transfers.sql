-- M2 schema: ledger, Funding, Transfers, Limits, idempotency keys and reconciliation, agreed in the
-- #33 design session. Constraint categories (ADR-0007) are listed in
-- services/wallet-service/docs/schema.md.
--
-- Assumes an empty database: M1's dev Wallets are wiped, not backfilled (docker compose down -v).
--
-- Money columns follow ADR-0004: NUMERIC without (p,s), paired with a currency, and a CHECK that
-- rejects a scale above the currency's minor units. The scale CHECK is written as
-- CASE currency WHEN 'INR' THEN ... ELSE false END so an unknown currency fails it, instead of
-- yielding null, which a CHECK treats as a pass.

-- ---------------------------------------------------------------------------------------------
-- Limits
-- ---------------------------------------------------------------------------------------------

-- One row per tier. Changed only by migrations, so git history is the audit trail of who changed a
-- Limit and when; wallet_app can only read it. Changing a row applies to every Wallet on that tier
-- at once, by design.
CREATE TABLE limit_tier (
    tier             text    NOT NULL,
    currency         text    NOT NULL,
    transfer_maximum numeric NOT NULL,
    outflow_limit    numeric NOT NULL,
    inflow_limit     numeric NOT NULL,
    balance_cap      numeric NOT NULL,
    -- The rolling Limit Window the Outflow and Inflow Limits are measured over: a Transfer counts
    -- while created_at > now - limit_window. It never resets at a calendar boundary.
    limit_window     interval NOT NULL,
    CONSTRAINT pk_limit_tier PRIMARY KEY (tier),
    CONSTRAINT ck_limit_tier_name CHECK (tier ~ '^[A-Z][A-Z_]{1,31}$'),
    CONSTRAINT ck_limit_tier_currency CHECK (currency IN ('INR')),
    CONSTRAINT ck_limit_tier_positive CHECK (
        transfer_maximum > 0 AND outflow_limit > 0 AND inflow_limit > 0 AND balance_cap > 0),
    CONSTRAINT ck_limit_tier_scale CHECK (CASE currency
        WHEN 'INR' THEN scale(transfer_maximum) <= 2 AND scale(outflow_limit) <= 2
                    AND scale(inflow_limit) <= 2 AND scale(balance_cap) <= 2
        ELSE false END),
    -- A single Transfer fits in the window, and a Customer can receive more than they can send.
    CONSTRAINT ck_limit_tier_order CHECK (
        transfer_maximum <= outflow_limit AND outflow_limit <= inflow_limit),
    CONSTRAINT ck_limit_tier_window CHECK (limit_window > interval '0')
);

-- Every Customer is REGULAR until KYC produces tiers. Amounts are a proposal for review: the
-- Balance Cap matches RBI's ₹2,00,000 cap for full-KYC PPIs.
INSERT INTO limit_tier (tier, currency, transfer_maximum, outflow_limit, inflow_limit, balance_cap,
                        limit_window)
VALUES ('REGULAR', 'INR', 50000.00, 100000.00, 200000.00, 200000.00, interval '24 hours');

-- ---------------------------------------------------------------------------------------------
-- Wallet: status and tier
-- ---------------------------------------------------------------------------------------------

-- No defaults: provisioning sets both explicitly, so a forgotten value fails instead of silently
-- becoming OPEN / REGULAR. Nothing changes either column in M2 (no freeze, close or tier change
-- yet), so wallet_app gets no UPDATE; tests set FROZEN and CLOSED as the migrator.
ALTER TABLE wallet
    ADD COLUMN status     text NOT NULL,
    ADD COLUMN limit_tier text NOT NULL,
    -- FROZEN and CLOSED both block sending, receiving and Funding. FROZEN can return to OPEN;
    -- CLOSED is final and only for an empty Wallet. The transitions arrive with that feature.
    ADD CONSTRAINT ck_wallet_status CHECK (status IN ('OPEN', 'FROZEN', 'CLOSED')),
    ADD CONSTRAINT fk_wallet_limit_tier FOREIGN KEY (limit_tier) REFERENCES limit_tier (tier);

-- ---------------------------------------------------------------------------------------------
-- Ledger (ADR-0006)
-- ---------------------------------------------------------------------------------------------

-- A single balance. Customer Ledger Accounts belong to a Wallet; System Ledger Accounts to nobody.
-- The Balance Cap is SUM(balance) over a Wallet's accounts, so M3's Pot accounts (kind POT, same
-- wallet_id) count without changing it.
CREATE TABLE ledger_account (
    id         uuid        NOT NULL DEFAULT uuidv7(),
    -- M3 adds 'POT' (to this CHECK and to ck_ledger_account_owner's customer list).
    kind       text        NOT NULL,
    wallet_id  uuid,
    currency   text        NOT NULL,
    -- The stored sum of this account's Postings, updated under FOR UPDATE in the same transaction
    -- as the Postings. The reconciliation job compares the two; it never corrects.
    balance    numeric     NOT NULL,
    created_at timestamptz NOT NULL,
    CONSTRAINT pk_ledger_account PRIMARY KEY (id),
    CONSTRAINT ck_ledger_account_kind CHECK (kind IN ('MAIN_BALANCE', 'FUNDING_CLEARING')),
    -- Customer kinds have a Wallet; System kinds have none.
    CONSTRAINT ck_ledger_account_owner CHECK ((kind IN ('MAIN_BALANCE')) = (wallet_id IS NOT NULL)),
    CONSTRAINT ck_ledger_account_currency CHECK (currency IN ('INR')),
    CONSTRAINT ck_ledger_account_balance_scale CHECK (CASE currency
        WHEN 'INR' THEN scale(balance) <= 2 ELSE false END),
    -- A Customer Ledger Account never goes negative; a System one may.
    CONSTRAINT ck_ledger_account_non_negative CHECK (wallet_id IS NULL OR balance >= 0),
    -- Target of posting's composite foreign key: a Posting's currency is its account's.
    CONSTRAINT uq_ledger_account_id_currency UNIQUE (id, currency),
    CONSTRAINT fk_ledger_account_wallet FOREIGN KEY (wallet_id) REFERENCES wallet (id)
);

-- Exactly one Main Balance per Wallet; also its lookup by Wallet.
CREATE UNIQUE INDEX uq_ledger_account_main_balance
    ON ledger_account (wallet_id) WHERE kind = 'MAIN_BALANCE';

-- One System Ledger Account per kind and currency, found by kind (no hard-coded id).
CREATE UNIQUE INDEX uq_ledger_account_system
    ON ledger_account (kind, currency) WHERE wallet_id IS NULL;

-- The Balance Cap's SUM over a Wallet's accounts. balance is deliberately not INCLUDEd: an index on
-- a column that every Posting updates would rule out HOT updates on the hottest rows.
CREATE INDEX ix_ledger_account_wallet ON ledger_account (wallet_id) WHERE wallet_id IS NOT NULL;

INSERT INTO ledger_account (kind, wallet_id, currency, balance, created_at)
VALUES ('FUNDING_CLEARING', NULL, 'INR', 0, now());

-- One atomic, immutable movement of money. Deliberately thin: it is the ledger's own key, the group
-- whose Postings sum to zero, and knows nothing about Transfers, Funding or Pots.
CREATE TABLE journal_entry (
    id        uuid        NOT NULL DEFAULT uuidv7(),
    posted_at timestamptz NOT NULL,
    CONSTRAINT pk_journal_entry PRIMARY KEY (id)
);

-- A signed amount on one Ledger Account within a Journal Entry. Negative is a debit.
CREATE TABLE posting (
    journal_entry_id  uuid    NOT NULL,
    ledger_account_id uuid    NOT NULL,
    amount            numeric NOT NULL,
    -- Must equal the account's currency: the composite foreign key makes drift impossible.
    currency          text    NOT NULL,
    -- At most one Posting per account per Journal Entry.
    CONSTRAINT pk_posting PRIMARY KEY (journal_entry_id, ledger_account_id),
    CONSTRAINT ck_posting_amount_non_zero CHECK (amount <> 0),
    CONSTRAINT ck_posting_amount_scale CHECK (CASE currency
        WHEN 'INR' THEN scale(amount) <= 2 ELSE false END),
    CONSTRAINT fk_posting_journal_entry FOREIGN KEY (journal_entry_id) REFERENCES journal_entry (id),
    CONSTRAINT fk_posting_ledger_account FOREIGN KEY (ledger_account_id, currency)
        REFERENCES ledger_account (id, currency)
);

-- Reconciliation's SUM(amount) per account, and the foreign key's lookups.
CREATE INDEX ix_posting_ledger_account ON posting (ledger_account_id);

-- At commit: a Journal Entry's Postings are in one currency and sum to zero. Non-zero amounts that
-- sum to zero already imply at least two Postings. Raised as a check violation named after the
-- trigger, so ADR-0007 classifies it by name; the message carries no values.
CREATE FUNCTION check_journal_entry_balanced() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF (SELECT count(DISTINCT currency) <> 1 OR sum(amount) <> 0
          FROM posting WHERE journal_entry_id = NEW.journal_entry_id) THEN
        RAISE EXCEPTION 'journal entry is unbalanced'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'trg_posting_balanced';
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER trg_posting_balanced
    AFTER INSERT ON posting
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION check_journal_entry_balanced();

-- At commit: a Journal Entry has Postings. An empty one would sum to zero vacuously, and the
-- posting trigger never fires for it.
CREATE FUNCTION check_journal_entry_has_postings() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM posting WHERE journal_entry_id = NEW.id) THEN
        RAISE EXCEPTION 'journal entry has no postings'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'trg_journal_entry_has_postings';
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER trg_journal_entry_has_postings
    AFTER INSERT ON journal_entry
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION check_journal_entry_has_postings();

-- ---------------------------------------------------------------------------------------------
-- Funding and Transfers (business records; each Completed one has exactly one Journal Entry)
-- ---------------------------------------------------------------------------------------------

-- Money entering a Wallet from outside FlowPay. M3 adds the payment-service reference.
CREATE TABLE funding (
    id               uuid        NOT NULL DEFAULT uuidv7(),
    wallet_id        uuid        NOT NULL,
    amount           numeric     NOT NULL,
    currency         text        NOT NULL,
    status           text        NOT NULL,
    decline_reason   text,
    -- The Balance Cap's value when it refused this Funding.
    limit_value      numeric,
    journal_entry_id uuid,
    created_at       timestamptz NOT NULL,
    CONSTRAINT pk_funding PRIMARY KEY (id),
    CONSTRAINT ck_funding_amount_positive CHECK (amount > 0),
    CONSTRAINT ck_funding_currency CHECK (currency IN ('INR')),
    CONSTRAINT ck_funding_amount_scale CHECK (CASE currency
        WHEN 'INR' THEN scale(amount) <= 2 AND scale(limit_value) <= 2 ELSE false END),
    CONSTRAINT ck_funding_status CHECK (status IN ('COMPLETED', 'DECLINED')),
    CONSTRAINT ck_funding_decline_reason
        CHECK (decline_reason IN ('WALLET_BALANCE_CAP_EXCEEDED', 'WALLET_NOT_OPEN')),
    -- Completed ⇔ has a Journal Entry and no reason; Declined ⇔ the reverse.
    CONSTRAINT ck_funding_outcome CHECK (
        (status = 'COMPLETED' AND journal_entry_id IS NOT NULL AND decline_reason IS NULL) OR
        (status = 'DECLINED'  AND journal_entry_id IS NULL     AND decline_reason IS NOT NULL)),
    CONSTRAINT ck_funding_limit_value CHECK (
        (limit_value IS NOT NULL) =
        (decline_reason IS NOT DISTINCT FROM 'WALLET_BALANCE_CAP_EXCEEDED')),
    CONSTRAINT uq_funding_journal_entry UNIQUE (journal_entry_id),
    CONSTRAINT fk_funding_wallet FOREIGN KEY (wallet_id) REFERENCES wallet (id),
    CONSTRAINT fk_funding_journal_entry FOREIGN KEY (journal_entry_id) REFERENCES journal_entry (id)
);

-- Activity's Funding branch: a Wallet's Funding, keyset on (created_at, id).
CREATE INDEX ix_funding_wallet ON funding (wallet_id, created_at, id);

-- A movement of money from one Customer's Main Balance to another's. decline_reason is the precise
-- reason; the sender sees WALLET_RECIPIENT_CANNOT_RECEIVE for the three recipient-side ones (the
-- API and TransferDeclined map it), so a sender never learns another Customer's state or Limits.
CREATE TABLE transfer (
    id                  uuid        NOT NULL DEFAULT uuidv7(),
    sender_wallet_id    uuid        NOT NULL,
    recipient_wallet_id uuid        NOT NULL,
    -- Each party's Handle when the Transfer was made: what the other party is shown, then and later.
    -- Never the current one: a Customer who changed their Handle to get away from someone must not
    -- have the new one shown on an old Transfer.
    sender_handle       text        NOT NULL,
    recipient_handle    text        NOT NULL,
    amount              numeric     NOT NULL,
    currency            text        NOT NULL,
    status              text        NOT NULL,
    decline_reason      text,
    -- The broken Limit's value at the time, so a later change doesn't make the decline look wrong.
    limit_value         numeric,
    journal_entry_id    uuid,
    -- The sender's optional note to the recipient: trimmed, absent rather than blank.
    note                text,
    -- When the Transfer was decided (Completed or Declined); one transaction, one instant.
    created_at          timestamptz NOT NULL,
    CONSTRAINT pk_transfer PRIMARY KEY (id),
    -- char_length counts characters (code points), as Java's validation does, not bytes. The control
    -- characters are spelled out (Unicode Cc, as Java's check), not [[:cntrl:]], whose meaning
    -- depends on the database's locale.
    CONSTRAINT ck_transfer_note CHECK (
        char_length(note) BETWEEN 1 AND 100 AND note = btrim(note)
        AND note !~ '[\x01-\x1f\x7f-\x9f]'),
    CONSTRAINT ck_transfer_not_self CHECK (sender_wallet_id <> recipient_wallet_id),
    CONSTRAINT ck_transfer_amount_positive CHECK (amount > 0),
    CONSTRAINT ck_transfer_currency CHECK (currency IN ('INR')),
    CONSTRAINT ck_transfer_amount_scale CHECK (CASE currency
        WHEN 'INR' THEN scale(amount) <= 2 AND scale(limit_value) <= 2 ELSE false END),
    CONSTRAINT ck_transfer_status CHECK (status IN ('COMPLETED', 'DECLINED')),
    CONSTRAINT ck_transfer_decline_reason CHECK (decline_reason IN (
        'WALLET_INSUFFICIENT_MAIN_BALANCE', 'WALLET_TRANSFER_MAXIMUM_EXCEEDED',
        'WALLET_OUTFLOW_LIMIT_EXCEEDED', 'WALLET_INFLOW_LIMIT_EXCEEDED',
        'WALLET_BALANCE_CAP_EXCEEDED', 'WALLET_SENDER_NOT_OPEN', 'WALLET_RECIPIENT_NOT_OPEN')),
    CONSTRAINT ck_transfer_outcome CHECK (
        (status = 'COMPLETED' AND journal_entry_id IS NOT NULL AND decline_reason IS NULL) OR
        (status = 'DECLINED'  AND journal_entry_id IS NULL     AND decline_reason IS NOT NULL)),
    CONSTRAINT ck_transfer_limit_value CHECK ((limit_value IS NOT NULL) = coalesce(decline_reason IN (
        'WALLET_TRANSFER_MAXIMUM_EXCEEDED', 'WALLET_OUTFLOW_LIMIT_EXCEEDED',
        'WALLET_INFLOW_LIMIT_EXCEEDED', 'WALLET_BALANCE_CAP_EXCEEDED'), false)),
    CONSTRAINT uq_transfer_journal_entry UNIQUE (journal_entry_id),
    CONSTRAINT fk_transfer_sender_wallet FOREIGN KEY (sender_wallet_id) REFERENCES wallet (id),
    CONSTRAINT fk_transfer_recipient_wallet FOREIGN KEY (recipient_wallet_id) REFERENCES wallet (id),
    -- A Handle is never deleted or reassigned, so it identifies its Wallet for ever.
    CONSTRAINT fk_transfer_sender_handle FOREIGN KEY (sender_handle) REFERENCES handle (handle),
    CONSTRAINT fk_transfer_recipient_handle FOREIGN KEY (recipient_handle) REFERENCES handle (handle),
    CONSTRAINT fk_transfer_journal_entry FOREIGN KEY (journal_entry_id) REFERENCES journal_entry (id)
);

-- Serves both the Outflow Limit (SUM of Completed amounts in the window, filtered on the included
-- status) and the sender's Activity, which includes Declined Transfers.
CREATE INDEX ix_transfer_sender
    ON transfer (sender_wallet_id, created_at, id) INCLUDE (amount, status);

-- Serves both the Inflow Limit and the recipient's Activity: a recipient only ever sees Completed
-- Transfers.
CREATE INDEX ix_transfer_recipient_completed
    ON transfer (recipient_wallet_id, created_at, id) INCLUDE (amount) WHERE status = 'COMPLETED';

-- ---------------------------------------------------------------------------------------------
-- Idempotency keys (#34; written by libs/platform)
-- ---------------------------------------------------------------------------------------------

-- The key row is the money transaction's first write. A concurrent duplicate's
-- INSERT ... ON CONFLICT (customer_id, idempotency_key) DO NOTHING waits on the uncommitted key,
-- then replays the stored response once the first commits, or runs afresh if it rolled back.
-- The response is filled in at the end of the same transaction, so a committed row always has one.
CREATE TABLE idempotency_key (
    -- Keys are scoped per Customer: two Customers may send the same key.
    customer_id     uuid        NOT NULL,
    idempotency_key text        NOT NULL,
    -- SHA-256 of method, path and body. Same key with a different hash → 422.
    request_hash    bytea       NOT NULL,
    response_status smallint,
    response_body   jsonb,
    -- The replayed headers: Content-Type and Location only. Date, trace and rate-limit headers
    -- describe the replay itself, so they are never stored.
    response_headers jsonb,
    created_at      timestamptz NOT NULL,
    -- created_at + flowpay.idempotency.key-ttl (24 hours); past it the key is a new request, and the
    -- purge deletes it.
    expires_at      timestamptz NOT NULL,
    CONSTRAINT pk_idempotency_key PRIMARY KEY (customer_id, idempotency_key),
    -- Java checks the format first (1-255 printable ASCII, no spaces → 400); this is the backstop.
    CONSTRAINT ck_idempotency_key_length CHECK (length(idempotency_key) BETWEEN 1 AND 255),
    CONSTRAINT ck_idempotency_key_request_hash CHECK (length(request_hash) = 32),
    CONSTRAINT ck_idempotency_key_response_status CHECK (response_status BETWEEN 200 AND 599),
    CONSTRAINT ck_idempotency_key_expiry CHECK (expires_at > created_at),
    -- The status and headers are written together; the body may stay NULL (a 204).
    CONSTRAINT ck_idempotency_key_response CHECK ((response_status IS NULL) = (response_headers IS NULL))
);

CREATE INDEX ix_idempotency_key_expires_at ON idempotency_key (expires_at);

-- ---------------------------------------------------------------------------------------------
-- Reconciliation
-- ---------------------------------------------------------------------------------------------

-- Evidence of a mismatch the reconciliation job found. The job only inserts; a human investigates
-- and resolves it by hand (resolved_at, resolution). Financial data is never corrected by a job.
-- An open row raises the ledger_discrepancies_open metric that Grafana alerts on.
CREATE TABLE ledger_discrepancy (
    id                uuid        NOT NULL DEFAULT uuidv7(),
    kind              text        NOT NULL,
    ledger_account_id uuid,
    journal_entry_id  uuid,
    expected          numeric     NOT NULL,
    actual            numeric     NOT NULL,
    detected_at       timestamptz NOT NULL,
    resolved_at       timestamptz,
    resolution        text,
    CONSTRAINT pk_ledger_discrepancy PRIMARY KEY (id),
    -- ACCOUNT_BALANCE: stored balance (actual) ≠ SUM of Postings (expected).
    -- JOURNAL_ENTRY_UNBALANCED: a Journal Entry's Postings sum to actual, not 0.
    -- LEDGER_NOT_ZERO: all balances together sum to actual, not 0.
    CONSTRAINT ck_ledger_discrepancy_kind CHECK (kind IN (
        'ACCOUNT_BALANCE', 'JOURNAL_ENTRY_UNBALANCED', 'LEDGER_NOT_ZERO')),
    CONSTRAINT ck_ledger_discrepancy_subject CHECK (
        (kind = 'ACCOUNT_BALANCE'
            AND ledger_account_id IS NOT NULL AND journal_entry_id IS NULL) OR
        (kind = 'JOURNAL_ENTRY_UNBALANCED'
            AND ledger_account_id IS NULL AND journal_entry_id IS NOT NULL) OR
        (kind = 'LEDGER_NOT_ZERO'
            AND ledger_account_id IS NULL AND journal_entry_id IS NULL)),
    CONSTRAINT ck_ledger_discrepancy_resolution CHECK ((resolved_at IS NULL) = (resolution IS NULL)),
    CONSTRAINT fk_ledger_discrepancy_ledger_account
        FOREIGN KEY (ledger_account_id) REFERENCES ledger_account (id),
    CONSTRAINT fk_ledger_discrepancy_journal_entry
        FOREIGN KEY (journal_entry_id) REFERENCES journal_entry (id)
);

-- One open discrepancy per subject: an hourly job that finds the same mismatch again inserts
-- ON CONFLICT DO NOTHING instead of a new row every hour.
CREATE UNIQUE INDEX uq_ledger_discrepancy_open ON ledger_discrepancy (
    kind, coalesce(ledger_account_id, journal_entry_id, '00000000-0000-0000-0000-000000000000'))
    WHERE resolved_at IS NULL;

-- ---------------------------------------------------------------------------------------------
-- Grants. wallet_app is DML only, and the ledger is insert-only: no UPDATE or DELETE on
-- journal_entry, posting, funding or transfer, so Journal Entries are immutable.
-- ---------------------------------------------------------------------------------------------

GRANT SELECT ON limit_tier TO wallet_app;
-- UPDATE (balance) is the only change to a Ledger Account, and is also what SELECT ... FOR UPDATE
-- requires.
GRANT SELECT, INSERT, UPDATE (balance) ON ledger_account TO wallet_app;
GRANT SELECT, INSERT ON journal_entry, posting, funding, transfer TO wallet_app;
-- UPDATE for the response written at the end of the transaction; DELETE for the purge and for an
-- expired key that is reused before the purge gets to it.
GRANT SELECT, INSERT, DELETE, UPDATE (response_status, response_body, response_headers) ON idempotency_key TO wallet_app;
GRANT SELECT, INSERT ON ledger_discrepancy TO wallet_app;
