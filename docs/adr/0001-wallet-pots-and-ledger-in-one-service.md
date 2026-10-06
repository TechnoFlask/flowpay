# Wallets, Pots and the ledger live in one service

Every movement of money between FlowPay's own Ledger Accounts (Transfers, Pot Deposits and Withdrawals, Funding) must be atomic. Wallets, Pots, Transfers and the double-entry ledger therefore all live in `wallet-service`, and each money movement is one database transaction. Splitting "wallet" and "transaction/ledger" into separate services was rejected. It would turn every Transfer into a saga with compensations, coupling two services so tightly that neither could change or deploy alone, in exchange for no independent scaling or ownership benefit.

## Consequences

- No saga is needed for internal money movement. Sagas show up only at boundaries with the outside world (the future payment-service for top-up and payout).
- External money rails will sit in a separate anti-corruption service (payment-service). It causes Funding through the same domain operation the v1 dev-only Funding trigger uses.
