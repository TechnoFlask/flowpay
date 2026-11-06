# Database constraint violations are classified, and the database's own messages are never logged

Rules are enforced in Java first and in the database as the last line of defence, so a violation means different things depending on the constraint. Each service registers its constraints, by name, into one of three categories:

| Category | Meaning | Client response | Logging |
|---|---|---|---|
| **Expected** | The constraint is the concurrency mechanism (e.g. `uq_transfer_idempotency`, `uq_handle`) | Domain outcome (replay, regenerate, no-op) | Normal |
| **Validation gap** | Client input that Java validation should have rejected | 422, generic | ERROR: names the missed rule |
| **Invariant breach** | A money or data invariant that Java failed to protect (e.g. non-negative balance, Journal Entry sums to zero, Posting immutability) | 500, generic, with `traceId` | ERROR and alert |

Unregistered constraints default to **Invariant breach**, so a new, unmapped constraint fails loudly. Constraint names follow a prefix convention (`pk_`, `uq_`, `ck_`, `fk_`, `trg_`) so they can be matched reliably. Primary keys are named explicitly too, instead of Postgres's default `<table>_pkey`, because some are Expected (an inbox's primary key is its deduplication).

## Consequences

- Postgres error messages and `DETAIL` include row values (for example `Failing row contains (…)`), which can carry PII. Only SQLSTATE, constraint name, table and category are logged, never the server's message or detail.
