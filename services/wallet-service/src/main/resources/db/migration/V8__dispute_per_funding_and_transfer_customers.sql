-- One dispute per Funding, each Transfer's two Customers on the row itself, and an index for the
-- PENDING Fundings every limit check sums.

-- Stripe allows one dispute per charge, and a top-up is one charge. Without this, two dispute ids
-- for one Funding would each hold up to the whole top-up.
CREATE UNIQUE INDEX uq_dispute_hold_funding ON dispute_hold (funding_id);

-- The Customers on both sides of a Transfer, taken from their Wallets when it is made. A Wallet's
-- Customer never changes, so this is a copy, not a second truth; the foreign keys below make sure
-- it matches. Listing Transfers then needs no join to wallet.
ALTER TABLE wallet
    ADD CONSTRAINT uq_wallet_id_customer UNIQUE (id, customer_id);

ALTER TABLE transfer
    ADD COLUMN sender_customer_id    uuid,
    ADD COLUMN recipient_customer_id uuid;

UPDATE transfer t
SET sender_customer_id    = s.customer_id,
    recipient_customer_id = r.customer_id
FROM wallet s, wallet r
WHERE s.id = t.sender_wallet_id
  AND r.id = t.recipient_wallet_id;

ALTER TABLE transfer
    ALTER COLUMN sender_customer_id SET NOT NULL,
    ALTER COLUMN recipient_customer_id SET NOT NULL,
    ADD CONSTRAINT fk_transfer_sender_customer
        FOREIGN KEY (sender_wallet_id, sender_customer_id) REFERENCES wallet (id, customer_id),
    ADD CONSTRAINT fk_transfer_recipient_customer
        FOREIGN KEY (recipient_wallet_id, recipient_customer_id) REFERENCES wallet (id, customer_id);

-- The PENDING Fundings of a Wallet, summed by every Transfer, top-up and limits read (they reserve
-- Balance Cap headroom). Without it the sum scans the Wallet's whole funding history.
CREATE INDEX ix_funding_wallet_pending
    ON funding (wallet_id) INCLUDE (amount) WHERE status = 'PENDING';
