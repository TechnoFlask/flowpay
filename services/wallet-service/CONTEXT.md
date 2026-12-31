# Wallet

Holds Verified Customers' money and records every movement of it in a double-entry ledger.

## Language

### Wallets and Pots

**Wallet**:
A Verified Customer's single store of money in FlowPay. It is provisioned automatically when their KYC is verified.
_Avoid_: Account (overloaded with Ledger Accounts and login accounts)

**Handle**:
A Wallet's unique, human-readable payment address (e.g. `anish.m@flowpay`). It is auto-generated at provisioning and the Customer can change it once. A Handle that has been used is retired and never reassigned.
_Avoid_: VPA (a UPI term for addresses on UPI rails), UPI ID, username

**Main Balance**:
The money in a Wallet that is not set aside in any Pot. It is the only money that can be sent.
_Avoid_: Available balance (reserved for when holds exist)

**Pot**:
A named portion of a Wallet's money set aside by the Customer. Money cannot be sent directly from a Pot.
_Avoid_: Sub-wallet, jar, vault

**Goal**:
An optional target amount and date on a Pot. It is shown as progress and never enforced.

**Pot Deposit**:
Moving money from the Main Balance into a Pot.
_Avoid_: Transfer, allocate

**Pot Withdrawal**:
Moving money from a Pot back to the Main Balance.
_Avoid_: Transfer, release

**Closing a Pot**:
Removing a Pot. Any money in it returns to the Main Balance.

### Money movement

**Transfer**:
A movement of money from one Customer's Main Balance to another Customer's Main Balance.
_Avoid_: Transaction, P2P transaction, payment

**Completed Transfer**:
A Transfer whose money moved. It always has exactly one Journal Entry.

**Declined Transfer**:
A Transfer refused for a business reason (insufficient Main Balance, a limit, or the recipient's state). It is recorded with its reason and has no Journal Entry.
_Avoid_: Failed transfer (reserved for technical failure)

**Note**:
The sender's optional short message to the recipient on a Transfer (at most 100 characters, one line). Both Customers see it.
_Avoid_: Description, memo, remark

**Counterparty**:
The other party to a Transfer, as one party sees it, shown by their Handle as it was when the Transfer was made. A Funding has none.
_Avoid_: payee, beneficiary (one direction only), contact (a named Handle, below)

**Contact**:
A Handle a Customer has given a name of their own. Only they see the name; the Handle's owner is never told. Any Handle can be named, even one that doesn't exist, so naming never reveals which are real.
_Avoid_: payee, beneficiary, nickname, friend

**Funding**:
Money entering a Wallet from outside FlowPay. Payment's Top-up opens it, and its id is the Top-up's id. It starts Pending, then settles once: Completed (the money is in the Main Balance), Declined (refused, with its reason; no money moved), or Cancelled (the Top-up was abandoned before the card was charged; no money moved). A Funding refused when opened is born Declined. Whether a card was charged or refunded is the Top-up's story, not the Funding's.
_Avoid_: Top-up (Payment's card payment that causes a Funding), deposit, injection

**Pending Funding**:
A Funding whose Top-up is in flight. It already counts towards the Funding Limit and reserves its room under the Balance Cap, so nothing else can take that room before its money arrives; settling releases the reservation. One still Pending more than an hour after opening is **stale**: its Top-up's workflow is gone, so a metric raises it. An operator recovers the Top-up in Payment, whose workflow then settles the Funding; only with nothing to recover do they cancel it here, after checking in Stripe that the card was never charged. Nothing expires it on its own.
_Avoid_: Hold (reserved for money set aside inside a balance)

**Dispute hold**:
Money a dispute on one of the Customer's top-ups holds back: moved from the Main Balance to the Wallet's Disputed account when the dispute opens, as much of the disputed amount as the Main Balance still has. Released back to the Main Balance if the dispute is won; forfeited (it went back to the card) if it is lost. It never grows, and it never takes money that arrived after it. The Customer sees the total as `disputedBalance`, apart from the Main Balance, and is told when it is placed and how it ended, without being told who disputed.
_Avoid_: Chargeback (the money movement at the card's bank), freeze (a Wallet status)

**Activity**:
A Customer's chronological history of money movements in their Wallet (Transfers sent and received, Pot Deposits and Withdrawals, Funding, dispute holds), including their own Declined Transfers and Declined Fundings. A Pending Funding is listed at once, at the moment it was opened, and keeps that place when it settles. A Cancelled Funding is listed only when the Customer asks for it, since no money moved. A dispute hold is listed when its money left the Main Balance and keeps that place, its status following the dispute (Held, then Released or Lost); a won dispute adds a second item when the money comes back, and a lost one adds none, since the Main Balance doesn't move again. A hold of nothing is not listed. A recipient never sees a Transfer that was Declined, and a sender sees a decline only as the sender may be told it (never the recipient's precise reason).
_Avoid_: Statement (reserved for a periodic document), transaction history, passbook

### Limits

A Limit is reached, not exceeded, by a total that lands exactly on it: only going over it is refused. Customers can see their own Limits and how much of each they have used.

**Limit Tier**:
A named set of the Limits and the Limit Window, shared by every Wallet on it (every Wallet is `REGULAR` for now). Changed only by migration, and a change applies to all its Wallets at once.
_Avoid_: Plan, level, KYC tier (KYC decides the tier; the tier is not KYC)

**Limit Window**:
A rolling period looking back from the current instant (e.g. the last 24 hours) over which Transfer and Funding totals are measured. It never resets at a calendar boundary.
_Avoid_: Daily limit (implies midnight reset)

**Outflow Limit**:
The maximum total a Wallet may send in Transfers within a Limit Window.
_Avoid_: Debit limit, spend limit

**Inflow Limit**:
The maximum total a Wallet may receive in Transfers within a Limit Window. It is higher than the Outflow Limit because the Customer cannot control incoming money. Funding does not count towards it: money from the Customer's own bank carries a different risk from money sent by others, and the Balance Cap bounds it.
_Avoid_: Credit limit (means borrowing capacity), receive limit

**Transfer Maximum**:
The largest amount a single Transfer may carry.
_Avoid_: Per-transaction limit

**Funding Maximum**:
The largest amount a single Funding may carry.
_Avoid_: Top-up limit

**Funding Limit**:
The maximum total a Wallet may be funded within a Limit Window, Pending Fundings included, so parallel Top-ups cannot slip past it together.
_Avoid_: Deposit limit

**Balance Cap**:
The maximum total money a Wallet may hold across its Main Balance and all Pots, counting what its Pending Fundings have reserved. Funding and incoming Transfers that would exceed it are refused.
_Avoid_: Wallet limit, max balance

### Ledger

**Ledger Account**:
A single balance in the ledger. Every Main Balance and every Pot is backed by exactly one, and so is each Wallet's Disputed account, which holds what its dispute holds took from the Main Balance.

**Customer Ledger Account**:
A Ledger Account that holds a Customer's money. Its balance can never be negative.

**System Ledger Account**:
A Ledger Account owned by FlowPay itself (for example, Funding Clearing). It may hold a negative balance by design.

**Journal Entry**:
One atomic, immutable movement of money, made up of Postings whose amounts sum to zero.
_Avoid_: Transaction (collides with database transactions)

**Posting**:
A signed amount applied to one Ledger Account within a Journal Entry. Negative is a debit and positive is a credit.
_Avoid_: Ledger line, entry (alone)

**Ledger discrepancy**:
A disagreement reconciliation found in the ledger's own numbers: a Ledger Account whose stored balance is not the sum of its Postings, a Journal Entry whose Postings don't sum to zero, or a currency whose balances together don't. It is recorded and counted by a metric, never corrected: a human resolves it.
