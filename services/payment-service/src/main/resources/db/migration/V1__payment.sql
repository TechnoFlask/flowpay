-- payment-service's database: created by infra/postgres/init with payment_migrator (owns the
-- schema) and payment_app (DML only, granted per table). No Debezium role: payment-service has no
-- outbox. The first tables (Top-ups) arrive with the top-up workflow; this baseline only makes the
-- migrate-payment job and the service's Flyway history start from version 1.
SELECT 1;
