# Authorization policies are pure functions in one shared library; each service enforces them locally

Keycloak authenticates; it holds no business authorization (no client roles per operation, no Authorization Services). Authorization answers one question: **may this principal attempt this action on this resource at all?** Every such rule lives in one place, the `authz` package of `libs/platform` (`io.github.technoflask.flowpay.platform.authz`), as a pure function `decide(principal, action, resourceAttributes) → Permit | Deny(reason)`. Each service is the enforcement point: it loads the resource's attributes from its own tables (including local replicas of other contexts' data), calls the policy, and rejects a denied request with 403 before any use case runs. No service calls another service or Keycloak to authorize.

The boundary is what is being authorized. A policy authorizes the **principal**: it may read who the caller is (Customer ID, roles), which resource is targeted, who owns it, and status flags that gate access to it (Wallet frozen, KYC verified). It never reads the request's values or the resource's state: amounts, balances, limits and state-machine transitions are the **integrity of the request**, and belong to domain objects and policies inside the service (ADR 0005), with violations reported as in ADR 0007, never as 403. The test for a new rule: if the honest answer to a violation is "you may not do this", it is a policy; if it is "you may, but not with these values" or "not in this state", it is a domain rule.

## Considered Options

- **Rules in Keycloak (Authorization Services, fine-grained client roles)**: rejected. Business rules would be split between realm configuration and code, invisible to code review and tests, and Keycloak would have to know FlowPay's resources.
- **Each service owns its own policies, shared library holds only the mechanism**: rejected. Rules change rarely and are worth auditing as one set ("everything that decides who can move money"). The usual cost of a shared library, version skew, does not apply: `libs:platform` is a project dependency in one Gradle build, so every service compiles against the same commit of the rules.
- **Policy-as-code engine (Cedar, OPA) with policies shipped as bundles**: rejected for now. It earns its cost when rules change faster than deploys or are edited by non-developers. Ours are static and changed by developers.
- **A central authorization service**: rejected. It puts a network hop and a single point of failure on every request, which ADR 0009 avoided for authentication for the same reasons.

## Consequences

- Policies are pure: no Spring, jOOQ, I/O or clock beyond what is passed in. ArchUnit enforces this as it does for `domain`. Policies are tested as decision tables.
- A Customer denied access to a resource owned by another Customer gets 404, the same response as for a resource that does not exist, so resource IDs cannot be probed. 403 is used only for gates that do not reveal existence: role gates (`ops`-only actions) and status gates on the caller's own resources (frozen Wallet, KYC not verified).
- Deny by default. Every action is a constant of the library's `Action` enum, constructed with its policy, so an action without a policy does not compile.
- A policy decides on the same data the operation acts on: resource attributes are loaded in the same transaction as the operation, never by an earlier separate read. Queries for Customer-owned resources are also scoped to the caller's Customer ID, so a missed policy check still cannot reach another Customer's data.
- Decisions are audited. Every Deny is logged with action, resource type, reason code and Customer ID, never request values. Every Permit for an `ops` principal is logged too.
- A policy change ships by redeploying every service built from that commit. During a rolling deploy, old and new rules coexist for minutes; a rule change that cannot tolerate that needs its own rollout plan.
- Rules are static; attributes are not. Freezing a Customer or revoking KYC is a data change that reaches other services as an event (ADR 0002) into a local replica, never a deploy. Each replicated attribute that a policy reads has a stated staleness budget, recorded with the replica table.
- Attributes are not added to the JWT as custom claims: they would be stale for the token's lifetime and tie them to Keycloak. The token carries identity and realm roles only (ADR 0009).
- Each service's schema includes the replica tables for the foreign attributes its policies read.
