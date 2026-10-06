# Context Map

FlowPay is a digital wallet where verified customers hold money, set it aside in pots, and pay each other. Each bounded context is one service.

## Contexts

- [KYC](./services/kyc-service/CONTEXT.md): verifies a Customer's identity and owns the result
- [Wallet](./services/wallet-service/CONTEXT.md): holds Customers' money (Wallets, Pots, Transfers, and the ledger that records every movement)
- [Notification](./services/notification-service/CONTEXT.md): tells Customers when something about their money or KYC has completed or changed

Identity (registration, login, credentials) belongs to Keycloak and is not a FlowPay context.

## Shared language

**Customer**:
A person registered with FlowPay, identified in every context by their identity-provider subject.
_Avoid_: User (outside auth), account holder, account

## Relationships

- **KYC → Wallet**: KYC publishes `KycVerified`; Wallet consumes it to provision the Customer's Wallet. No synchronous calls.
- **KYC → Notification**: KYC publishes `KycVerified` / `KycRejected`; Notification consumes them.
- **Wallet → Notification**: Wallet publishes `WalletProvisioned`, Transfer and Funding events; Notification consumes them.
- All events leave a context through that context's transactional outbox (see ADR-0002). Contexts share event contracts only, never domain types or tables.
