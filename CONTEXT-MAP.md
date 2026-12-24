# Context Map

FlowPay is a digital wallet where verified customers hold money, set it aside in pots, and pay each other. Each bounded context is one service.

## Contexts

- [KYC](./services/kyc-service/CONTEXT.md): verifies a Customer's identity and owns the result
- [Wallet](./services/wallet-service/CONTEXT.md): holds Customers' money (Wallets, Pots, Transfers, and the ledger that records every movement)
- [Notification](./services/notification-service/CONTEXT.md): tells Customers when something about their money or KYC has completed or changed
- [Payment](./services/payment-service/CONTEXT.md): moves money between FlowPay and outside payment providers (card top-ups through Stripe)
- [Reporting](./services/reporting-service/CONTEXT.md): gives admins daily totals and current counts, from events, holding no personal data

Identity (registration, login, credentials) belongs to Keycloak and is not a FlowPay context. Neither is `gateway-service`, the one address clients call: it routes requests and holds no domain rules (ADR-0015).

## Shared language

**Customer**:
A person registered with FlowPay, identified in every context by their identity-provider subject.
_Avoid_: User (outside auth), account holder, account

## Relationships

- **KYC → Wallet**: KYC publishes `KycVerified`; Wallet consumes it to provision the Customer's Wallet. No synchronous calls.
- **KYC → Notification**: KYC publishes `KycVerified` / `KycRejected`; Notification consumes them.
- **Wallet → Notification**: Wallet publishes `WalletProvisioned`, Transfer and Funding events; Notification consumes them.
- **Payment → Wallet**: Payment's top-up workflow calls Wallet's activities (Open Funding, FundWallet, Cancel Funding) through Temporal, on Wallet's own task queue (ADR-0013). The activity interfaces in `libs/contracts` are the only thing they share.
- **Wallet, Payment → Reporting**: Reporting consumes their events into its own projections (ADR-0014). No synchronous calls.
- All events leave a context through that context's transactional outbox (see ADR-0002). Contexts share event contracts only, never domain types or tables.
