# API gateway: build plan (S-40)

Written 2026-12-24, so the build can resume from here alone. The decisions are in `decision-log.md`,
section **S-40**.

## Ground rules

- **Where:** a new branch `m5/gateway` from `main` (266e3e3), one commit or more per step.
- **Commits:** no Claude attribution; no S-/I- ids or mention of the decision log. Explicit paths.
- **Files:** Write/Edit for source, never Bash rewrites.
- **After every step:** the gateway's `check`. At the end: full `./gradlew check`, then e2e.
- Each step works and is tested by itself. Explain it to the user before starting the next.

## Steps

### 1. A gateway that only routes

New module `services/gateway-service`, port 8080. `/api/v1/…` goes to the right service with `/api`
removed; `/webhooks/stripe/**` goes to payment-service unchanged.

| Path after `/api` | Service |
|---|---|
| `/v1/kyc/**` | kyc |
| `/v1/wallets/**`, `/v1/transfers/**`, `/v1/fundings/**`, `/v1/ops/fundings/**` | wallet |
| `/v1/top-ups/**`, `/v1/ops/top-ups/**`, `/v1/ops/disputes/**` | payment |
| `/v1/notifications/**` | notification |
| `/v1/admin/**` | reporting |

- One timeout per service. payment's must be longer than the 10 s a top-up start may take.
- The trace starts here and continues into the service. Request log: method, path, status, duration.
- Our problem response shape for the gateway's own errors.
- Also the ADR, and the ADR-0009 and ADR-0010 amendments.
- **Done when:** each path reaches its service, an unlisted path is a 404, a hung service is a 504,
  and one trace covers gateway and service.

Watch for:
- `spring-service` brings jOOQ, code generation and Postgres. The gateway has no database, so the
  convention plugin needs splitting.
- Spring Cloud isn't in the build yet. Boot 4.1 needs release train 2025.1.2 or later.

### 2. Token checks for header callers

A JWT in `Authorization` is verified (signature, issuer, expiry) and forwarded. `/v1/ops` needs `ops`,
`/v1/admin` needs `admin`. Webhook paths need no token.

- **Done when:** no token or a bad one is a 401, a Customer on a staff path is a 403, neither reaches
  a service, and Bruno works through the gateway.

Watch for: `libs:platform` already has a filter chain with the staff rules. Reuse it for header
callers instead of copying it.

### 3. Browser login

Login through Keycloak, session cookie, token added to each forwarded request, refresh, logout, CSRF.

- A new Keycloak client `flowpay-gateway` with a secret (from the environment) and PKCE.
- Cookie: `HttpOnly`, `Secure`, `SameSite`. The browser's cookie is not forwarded to services.
- An API call without a session is a 401, never a redirect to the login page.
- A failed refresh ends the session and answers 401. Logout also ends Keycloak's session.
- **Done when:** a scripted login gets a cookie and no token; calls work after the token expired;
  a logged-out cookie is refused; a write without the CSRF token is a 403; two devices are independent.

Watch for:
- Spring's default token store is in memory and per user, with nothing that expires entries.
  **Proposal, ask the user first:** keep the tokens inside the session itself, in the same memory,
  instead of a separate Caffeine cache. The session already expires and dies on logout. The session id
  also changes at login, which would orphan a cache entry keyed by it.
- `SameSite=Strict` cookies aren't sent on the redirect back from Keycloak; `Lax` may be needed.

### 4. Rate limits

The table in S-40.6, with Bucket4j and Caffeine.

- 429 with `Retry-After`. The caller's address comes from `X-Forwarded-For` only if Caddy sent it.
- **Done when:** each limit refuses the next request, two Customers don't share one, a forged
  `X-Forwarded-For` changes nothing, and a valid session is never blocked by the no-session limit.

Watch for:
- The gateway's own limiter runs only on requests it forwards. A 401 or a login start never gets that
  far, so the no-session limit needs its own filter in front of the security check.
- Counters must not be evicted while in use, or filling the cache would reset a limit.

### 5. Circuit breakers

One per service. Counts timeouts, failed connections and 5xx except 503. An open breaker is a 503.

- **Done when:** a dead payment-service opens its breaker while wallet still answers, 4xx never opens
  one, and it closes again after recovery.

Watch for: the breaker library has its own short default timeout. Only step 1's timeout may apply.

### 6. Put it together

Changed 2026-12-25 (S-40.19): Caddy moved to just before deployment. Stop after each part and explain it.

- 6a. Gateway as an image in the end-to-end stack, which CI runs.
- 6b. An end-to-end test through the gateway: log in, transfer, read the activity.
- 6c. `stripe listen` through the gateway, the README, and Bruno (its addresses already point there).
- Later, with Caddy: every "for step 6" note about Caddy under Progress. Discuss first: the user wants to
  learn reverse proxies. Open question left with them: behind Caddy every request comes from Caddy's
  address, so how does the gateway find the real caller, and how could someone abuse that?
- **Done when:** full check and e2e pass, and the user has run Bruno through the gateway.

## Not in this build

The real domain, certificates, the public Keycloak address, closing every other port, and the
deploy-readiness review (S-37.9 to S-37.12): deployment work. The Angular app is its own piece.

## Progress

- 2026-12-24: plan written.
- 2026-12-24: step 1 built on `m5/gateway` in the `main` folder (I-43). Differences from the plan: one
  timeout for all services (row 0.43), and the token check already works, because `libs:platform`
  brings it. Left for step 2: the staff rules on `/api/v1/ops` and `/api/v1/admin` (the platform's
  match only `/v1/…`), the ADR-0010 amendment, and Bruno through the gateway.
- 2026-12-24: step 2 built on `m5/gateway` (I-43.8 to I-43.11). Bruno's addresses all point at the
  gateway, but nobody has run the collection through it yet. `stripe listen` still forwards straight
  to payment-service: move it with Caddy in step 6. Step 3 starts with a talk with the user (they
  asked for it), including the open proposal on where the tokens are kept.
- 2026-12-24: step 3 built on `m5/gateway` (S-40.11 to S-40.14, I-43.12 to I-43.16), and tried on a
  real Keycloak in a throwaway container. The local Keycloak must be recreated once to get the new
  client: `docker compose -f infra/compose.yaml up -d --force-recreate keycloak`. For step 6: behind
  Caddy the gateway needs the forwarded headers (its redirect address and the CSRF cookie's `Secure`
  depend on them), and Caddy must also route `/oauth2`, `/login/oauth2` and `/logout`.
- 2026-12-24: step 4 built on `m5/gateway` (S-40.15 to S-40.18, I-43.17 to I-43.21), account lock tried on a
  real Keycloak. For step 6: behind Caddy every request comes from Caddy's address, so without the
  forwarded headers everyone would share one logged-out limit; trust them only from Caddy. Also decide
  there whether Caddy limits Keycloak's login page by address, and keep `/actuator` closed to the outside.
- 2026-12-24: step 5 built on `m5/gateway` (I-43.22, I-43.23). For step 6: the gateway closes an idle
  connection after 60 s, so Caddy must drop its own sooner (its default is 2 minutes), or a request can
  hit a connection that is just closing. Caddy should also limit how long a body may take in total: the
  10 s here only limits each pause.
- 2026-12-25: step 6a built on `m5/gateway`: the gateway's image runs in the e2e stack, which CI starts.
  The Dockerfile and `ci.yml` needed no change. The 10 existing e2e tests pass but still call the services
  directly; 6b adds the one through the gateway. Tried by hand in the container: all five services, the
  webhook path, a 403 for ops on the admin path, and the redirect to Keycloak.
- 2026-12-25: step 6b built on `m5/gateway`: `GatewayEndToEndTest`, a browser that logs in through the real
  Keycloak page, sends a Transfer, reads it in the Activity and logs out. The other e2e tests still call the
  services directly. Webhooks through the gateway are not in it: `StripeFake` posts to payment-service.
- 2026-12-27: step 6c built on `m5/gateway`: `stripe listen` and the e2e tests' Stripe events go to the
  gateway; README and Bruno docs updated. Full check (1,443 tests) and e2e (11) pass. Left before the PR:
  the user recreates the local Keycloak and runs Bruno through the gateway, with the real `stripe listen`.
- 2026-12-27: the user ran the whole Bruno collection through the gateway on a wiped stack: all passed.
  PR 74 merged to `main` the same day (41d7488). The PR's CI was green, but the run on `main` failed on a
  Kafka startup crash, not the gateway; fixed by PR 75 (I-44). The gateway is done; what is left waits for
  Caddy and deployment. Next: the Angular frontend, design first.
