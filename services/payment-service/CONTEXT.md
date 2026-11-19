# Payment

Moves money between FlowPay and outside payment providers. In M3 that is card top-ups through Stripe: a Customer pays by card and the money lands in their Wallet. Payment never holds money itself; it asks Wallet, which alone owns money (ADR-0001), to credit the Wallet.

## Language

**Top-up**:
A Customer's payment by card that funds their Wallet. Run as a saga by a Temporal workflow whose id is the Top-up id (ADR-0013). On the Wallet side it becomes a Funding.
_Avoid_: deposit, load, recharge

## Relationships

- **Payment → Wallet**: the Top-up workflow calls Wallet's activities (`contracts.activities.wallet`) on Wallet's task queue. No HTTP between them.
