# Reporting: schema

The skeleton (#66) holds only the platform inbox; each projection arrives with the issue that fills it. The migration is [V1__inbox.sql](../src/main/resources/db/migration/V1__inbox.sql).

| Table | Holds |
|---|---|
| `inbox` | Processed events, keyed by `(consumer_group, event_id)` and written by the platform's `EventDispatcher`. Kept 14 days, past the topics' and DLTs' 7 days each, then purged by the service. |

Reporting publishes no events, so there is no `outbox`, no publication and no `reporting_debezium` role.

## Constraint registry (ADR-0007)

No client input reaches these tables, only events, so there are no Validation gaps.

| Constraint | Category | Fires when | Handling |
|---|---|---|---|
| `pk_inbox` | Expected | An event is redelivered | `ON CONFLICT (consumer_group, event_id) DO NOTHING`; 0 rows means skip |

## Grants

| Table | `reporting_app` |
|---|---|
| `inbox` | SELECT, INSERT, DELETE |
