-- reporting-service's first schema (issue #66): only the platform inbox, which the EventDispatcher
-- writes for every event it hands to a handler. The projections come with the issues that fill
-- them. Constraint categories (ADR-0007) are listed in services/reporting-service/docs/schema.md.

CREATE TABLE inbox (
    consumer_group text        NOT NULL,
    event_id       uuid        NOT NULL,
    processed_at   timestamptz NOT NULL,
    CONSTRAINT pk_inbox PRIMARY KEY (consumer_group, event_id)
);

-- The retention purge deletes by age.
CREATE INDEX ix_inbox_processed_at ON inbox (processed_at);

-- Grants. reporting_app is DML only. Reporting publishes no events, so there is no outbox and no
-- debezium role.
GRANT SELECT, INSERT, DELETE ON inbox TO reporting_app;
