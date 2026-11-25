-- Smaller REGULAR limits for the local compose stack and the e2e test, never production (S-25.7).
--
-- Production's numbers (Balance Cap ₹2,00,000, Funding Limit ₹1,00,000 per 24 h) make the Balance
-- Cap unreachable in one Bruno run. These keep every limit's logic and its order, at sizes a run
-- can reach: C fills to the cap with two ₹5,000 top-ups.
--
-- Not a versioned migration: this location (db/local) is added only by infra/compose.yaml's
-- migrate-wallet job and the e2e module, never by a deploy. Flyway runs an afterMigrate callback
-- after every migrate, so these values win over any later V-migration that changes the tier.
--
-- The table comment marks the database: wallet-service refuses to start on a marked database
-- outside the local and e2e profiles (LocalLimitsGuard).

UPDATE limit_tier
SET transfer_maximum = 5000.00,
    outflow_limit    = 10000.00,
    inflow_limit     = 20000.00,
    balance_cap      = 10000.00,
    funding_maximum  = 5000.00,
    funding_limit    = 10000.00
WHERE tier = 'REGULAR';

COMMENT ON TABLE limit_tier IS 'flowpay:local-limits';
