# Wallets are provisioned from the KycVerified event

Creating a Wallet involves no decision by the Customer, so there is no "create wallet" API. `wallet-service` provisions the Wallet when it consumes `KycVerified` from the KYC context. The KYC gate is enforced by reacting to an event, not by a synchronous call from Wallet to KYC at request time.

## Consequences

- Provisioning must be idempotent, since redelivered `KycVerified` events must not create a second Wallet. A unique Wallet per Customer is enforced in the database.
- Once KYC can be suspended or revoked, Wallet will need its own local view of KYC status, fed by events.
