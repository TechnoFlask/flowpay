# Money is NUMERIC in Postgres and BigDecimal in Java, never rounded implicitly

Storing amounts as `BIGINT` minor units is the common alternative. We chose `NUMERIC` / `BigDecimal` because decimal amounts read naturally and BigDecimal's API makes decimal arithmetic explicit and safe; the performance cost is negligible. Every amount is paired with an ISO-4217 currency code (INR only for now, behind a `CHECK … IN (…)` list).

## Consequences

- Columns are not declared `NUMERIC(p,s)`, because Postgres silently rounds to the declared scale before CHECK constraints run. A constraint rejects any amount whose scale exceeds its currency's minor units instead.
- The Java `Money` value object (`libs/money`, plain Java, shared by the services that compute with amounts) sets scale with `RoundingMode.UNNECESSARY` (it throws instead of rounding), compares with `compareTo` rather than `equals`, and is never built from a `double`.
- Amounts travel as JSON strings in APIs and events.
