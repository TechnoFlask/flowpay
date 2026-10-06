# The Ledger is a domain service, and money movements span aggregates in one transaction

DDD guidance is to modify one aggregate per transaction. A Transfer, though, must atomically record the Transfer, post a Journal Entry, and update two Ledger Account balances. We deliberately break the guideline. Balances are not held by Wallet or Transfer; the **Ledger** is a domain service with a single entry point that posts a Journal Entry. It locks the affected Ledger Accounts with `SELECT … FOR UPDATE` in ascending ID order, checks balance and limit invariants under those locks, and writes the Postings, all inside the caller's database transaction. Wallet (which contains its Pots) and Transfer are aggregates that *use* the Ledger.

## Considered Options

- Optimistic locking with version columns: rejected. Hot Wallets would cause retry storms, and retrying money operations correctly is expensive.
- `SERIALIZABLE` with retry on `40001`: valid, but harder to reason about and to explain than explicit row locks.

## Consequences

- Lock waits hold a pooled DB connection, not just a (virtual) thread. Money transactions set `lock_timeout`, stay short, and never make remote calls. A timeout or deadlock (`55P03`, `40P01`) returns 503 with `Retry-After`. A deadlock means the lock ordering has been violated and is alerted on as a bug.
