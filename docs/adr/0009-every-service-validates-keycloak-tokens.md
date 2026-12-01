# Every service validates Keycloak access tokens itself; the Customer ID is the token's `sub`

Identity (registration, login, credentials) belongs to Keycloak, realm `flowpay`. Each service is an OAuth2 resource server. It validates every request's bearer JWT on its own: signature against the realm's JWKS, issuer, and expiry. No component in front of a service is a security boundary, including the gateway planned for M5. A request that reaches a service without a valid token is rejected there, even if it came through the gateway or from inside the network. The **Customer ID** is the token's `sub` claim: Keycloak's user ID, a UUID that never changes for the user's lifetime. Roles are Keycloak realm roles (`customer`, and the staff roles `ops` and `admin`, ADR-0010), read from the `realm_access.roles` claim.

## Considered Options

- **Validate only at the gateway, which forwards trusted headers (`X-Customer-Id`)**: rejected. Anything that can reach a service directly (a misrouted request, another compromised service, a debug port) could then act as any Customer by setting a header. Validating a JWT locally costs one signature check against cached keys, so the cheap option is also the safe one.
- **Opaque tokens checked by introspection**: rejected. Every request would call Keycloak, putting it on the hot path for latency and availability. A JWT is checked offline against cached JWKS. The cost is that a revoked token stays valid until it expires, so access tokens are short-lived (5 minutes).
- **FlowPay's own Customer ID, mapped from `sub` through a lookup table**: rejected for now. It adds a lookup on every request and a table to keep in sync, for the sake of a possible future move off Keycloak. If that move happens, Keycloak can export users with their IDs, and a new identity provider can be loaded with them or mapped once.

## Consequences

- Tokens are signed with ES256 (ECDSA P-256), and services accept no other algorithm. The realm's default signature algorithm and the services' `jws-algorithms` must change together.
- Services reject a token whose `sub` is not a UUID, so the Customer ID can be stored as a Postgres `uuid` everywhere.
- Events carry the Customer ID as data. M1 has no service-to-service HTTP calls, so there is no token relay and no client-credentials flow yet. Adding one later needs its own decision.
- Revocation takes effect only when the access token expires. A disabled user keeps access for at most the token lifetime.
- Audience (`aud`) is not checked yet. Every token issued by the `flowpay` realm is accepted. This holds only while every client in the realm is a FlowPay client.
- Token validation, role mapping and Customer ID extraction live once, in the `platform` starter. Services do not configure security themselves.
