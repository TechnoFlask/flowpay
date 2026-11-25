-- M3 (#54): a per-Wallet Disputed Ledger Account, the Customer account a dispute hold moves money
-- into until the dispute is won (back to the Main Balance) or lost (to Funding Clearing). It is
-- created with every Wallet, beside its Main Balance, because Ledger.lockWithWholeWallet refuses a
-- Wallet that gains an account while it is being locked. Agreed in the #54 design session;
-- constraint categories (ADR-0007) are listed in services/wallet-service/docs/schema.md.
--
-- Assumes no Wallet rows: local databases are wiped, not migrated (docker compose down -v), so no
-- Wallet exists without its Disputed account and there is no backfill.

ALTER TABLE ledger_account
    DROP CONSTRAINT ck_ledger_account_kind,
    DROP CONSTRAINT ck_ledger_account_owner;

ALTER TABLE ledger_account
    ADD CONSTRAINT ck_ledger_account_kind
        CHECK (kind IN ('MAIN_BALANCE', 'DISPUTED', 'FUNDING_CLEARING')),
    -- Customer kinds have a Wallet; System kinds have none.
    ADD CONSTRAINT ck_ledger_account_owner
        CHECK ((kind IN ('MAIN_BALANCE', 'DISPUTED')) = (wallet_id IS NOT NULL));

-- Exactly one Disputed account per Wallet; also its lookup by Wallet.
CREATE UNIQUE INDEX uq_ledger_account_disputed
    ON ledger_account (wallet_id) WHERE kind = 'DISPUTED';
