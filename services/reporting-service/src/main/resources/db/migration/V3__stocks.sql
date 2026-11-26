-- Wallet and dispute stocks (issue #68, ADR-0014): current counts, one row per thing, with no
-- history. Constraint categories (ADR-0007) are listed in services/reporting-service/docs/schema.md.

-- One row per WalletProvisioned, keyed by its event id (the CloudEvents ce_id), like the facts: a
-- Wallet row never moves, so it needn't be found again, and an event id points at nothing once
-- wallet's outbox and the topic drop it, 7 days on. The count is the number of rows. It costs a
-- double count if wallet-service ever published one Wallet twice under two event ids.
CREATE TABLE wallet (
    event_id uuid NOT NULL,
    CONSTRAINT pk_wallet PRIMARY KEY (event_id)
);

-- One row per dispute, keyed by Stripe's dp_… id, which every dispute event carries: a Won must find
-- the row its Opened wrote, to move it. Opaque, never checked by its prefix.
--
-- status is the rank OPEN (1) < LOST (2) < WON (3), from DisputeStatus.rank(), and only ever rises:
-- the upsert compares in its own WHERE, so the order events arrive in, a late win (LOST → WON) and a
-- redelivery all leave the right status. amount and currency are the disputed amount, which
-- payment-service never changes.
CREATE TABLE dispute (
    dispute_id text     NOT NULL,
    status     smallint NOT NULL,
    amount     numeric  NOT NULL,
    currency   text     NOT NULL,
    CONSTRAINT pk_dispute PRIMARY KEY (dispute_id),
    CONSTRAINT ck_dispute_id CHECK (length(dispute_id) BETWEEN 1 AND 255),
    CONSTRAINT ck_dispute_status CHECK (status IN (1, 2, 3)),
    CONSTRAINT ck_dispute_amount CHECK (amount > 0)
);

-- Grants. A Wallet row is written once; a dispute row moves only its status.
GRANT SELECT, INSERT ON wallet, dispute TO reporting_app;
GRANT UPDATE (status) ON dispute TO reporting_app;
