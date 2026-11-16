# The Ledger is a domain service, and money movements span aggregates in one transaction

DDD guidance is to modify one aggregate per transaction. A Transfer, though, must atomically record the Transfer, post a Journal Entry, and update two Ledger Account balances. We deliberately break the guideline. Balances are not held by Wallet or Transfer; the **Ledger** is a domain service and the only writer of balances. A movement makes two calls, both inside the caller's database transaction:

1. **Lock**: the Ledger locks every Ledger Account the movement touches, in one `SELECT … ORDER BY id FOR UPDATE` (ascending ID order), and returns their balances as read under those locks.
2. **Post**: the caller checks its business rules against those locked balances (enough Main Balance, the Balance Cap, the Transfer Limits) and, if they pass, hands the Ledger a Journal Entry. The Ledger checks its own invariants (the Postings sum to zero in one currency, every account was locked, a Customer Ledger Account never goes negative) and writes the Journal Entry, its Postings and the balances.

Business rules stay with the feature that owns them; the Ledger knows no Funding or Transfer, and of a Wallet only its id: a Ledger Account records its owner's id (a Wallet's), so the Ledger can lock or sum all of one Wallet's accounts, but it never loads or interprets a Wallet. Because the checks run under the Ledger's locks, they still hold when it posts. Wallet (which contains its Pots), Funding and Transfer *use* the Ledger.

## Considered Options

- Optimistic locking with version columns: rejected. Hot Wallets would cause retry storms, and retrying money operations correctly is expensive.
- `SERIALIZABLE` with retry on `40001`: valid, but harder to reason about and to explain than explicit row locks.
- A single `post` call that also checks the business rules: rejected. The Ledger would have to know every feature's Limits and decline reasons, and a declined movement (recorded, but posting nothing) would have to come back out of it.

## Consequences

- Only the Ledger's lock can produce locked balances (an ArchUnit rule), so a feature can't check against balances it read without the locks.
- Lock waits hold a pooled DB connection, not just a (virtual) thread. Money transactions set `lock_timeout` (the Ledger sets one if the caller hasn't), stay short, and never make remote calls. A timeout or deadlock (`55P03`, `40P01`) returns 503 with `Retry-After`. A deadlock means the lock ordering has been violated and is alerted on as a bug.
