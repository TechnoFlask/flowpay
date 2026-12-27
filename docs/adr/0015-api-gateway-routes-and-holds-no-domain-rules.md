# Clients call one API gateway, which routes and holds no domain rules

Five services listen on five addresses, and a client had to know them all. `gateway-service` is the one address instead: Spring Cloud Gateway (the servlet variant, Server WebMVC), forwarding each path to the service that owns it. `/api/v1/transfers` at the gateway is `/v1/transfers` at wallet-service. Only listed paths are forwarded; anything else is a 404.

The test for whether a job belongs in the gateway: **does it need to know what a Transfer or a Wallet is?** If it does, it stays in the service. Routing, token checks, rate limits, timeouts, tracing and request logs don't. Transfer limits do.

The gateway is not a security boundary. It refuses a request without a valid token, and one to a staff path without its role, but every service still checks both itself (ADR-0009, ADR-0010).

## Browser login

A browser never holds a token. It logs in through the gateway, which is Keycloak's confidential client `flowpay-gateway` (authorization code with PKCE), and gets a session cookie: `HttpOnly`, `Secure`, `SameSite=Lax`. The access and refresh tokens stay in that session, in the gateway's memory. The gateway adds the access token to each request it forwards, refreshing it first if it has expired, and removes the cookies. A caller with an `Authorization` header, such as Bruno, has no session and skips all of this.

- **How long a login lasts:** 10 minutes without a request, and 1 hour after the password was entered, however active. The hour is the gateway's own check. Keycloak's equivalent continues the old session's clock when the user logs in again in the same browser. Every login asks for the password.
- **Logout** (`POST /logout`) ends the session, deletes the cookie and ends Keycloak's session, which the gateway asks Keycloak for directly.
- **No session** is a 401, never a redirect. If Keycloak refuses to refresh a token, the session ends: 401. If Keycloak doesn't answer, the session stays: 503 `TEMPORARILY_UNAVAILABLE`.
- **CSRF:** a write in a session needs the `XSRF-TOKEN` cookie's value in an `X-XSRF-TOKEN` header, or it is a 403. Another site can make a browser send our cookies, but can't read them to fill in the header.

## Rate limits

Over a limit is a 429 `TOO_MANY_REQUESTS` with `Retry-After`, and nothing is forwarded. Each limit is a token bucket holding one minute's requests and refilling evenly: a burst is fine, but can't be kept up.

| Requests | Counted by | Per minute |
|---|---|---|
| `POST /v1/transfers` | Customer | 10 |
| `POST /v1/top-ups` | Customer | 5 |
| Other writes | Customer | 30 |
| Reads | Customer | 120 |
| Without a login, login attempts included | Address | 20 |
| Stripe's webhooks | Address | 300 |

- **By Customer** only once the token or session has been checked. An id read before that could be made up. A Customer's sessions and tokens share one count.
- **By address**, before Spring Security, because it answers a login start or a missing login itself. A logged-in browser is never held to its address's limit, since many people can share one. A caller with an `Authorization` header is counted there only when the token is refused, but once the address is over the limit, that covers good tokens too.
- The address is the connection's own, never `X-Forwarded-For`, which anyone can write. An IPv6 address counts as its first 64 bits.
- Password guesses never reach the gateway: they are typed on Keycloak's page. Keycloak locks the account instead (`infra/README.md`).

## Circuit breakers

Each service has its own breaker. When at least half of the last minute's requests to it failed, of 10 or more, the gateway stops calling it and answers 503 `TEMPORARILY_UNAVAILABLE` at once. After 10 seconds it lets 3 requests through, and calls the service again once they work. A hung service then can't keep every client waiting for the timeout, and the other services aren't affected.

- **A failure** is a timeout, a failed or broken connection, or a 5xx. A 4xx is a correct answer. So is a 503, which payment-service gives quickly when only starting Top-ups is down.
- Stripe's webhooks share payment-service's breaker. Stripe sends a refused one again.
- The gateway reads a request's whole body, up to 1 MB, before calling the service. A client that pauses for 10 seconds gets a 408 and is never held against the service. The gateway library would otherwise read the body from another thread, which kept reading after the timeout and swallowed part of the next client's request.

## Considered Options

- **Breakers between the services too**: rejected. They talk through Kafka and Temporal, not direct calls.
- **Spring Cloud's circuit breaker filter**: rejected. It runs each request on another thread with a timeout of its own, 1 second by default. Resilience4j is used directly.
- **A fixed window that resets each minute**: rejected. Two full bursts fit around the reset.
- **Counting by address and port**: rejected. The port changes with each connection, so reconnecting would bring a fresh limit.
- **Counters in Redis**: rejected, like the sessions. A restart refills every bucket.
- **The gateway library's own rate limiter**: rejected. It sees only requests that are forwarded, so no login attempts and no refused ones.

- **Tokens in the browser (`localStorage`, or JavaScript memory)**: rejected. Any script injected into the page could take them and use them elsewhere. With a session cookie it can act only from that page, while it is open.
- **Sessions in Redis**: rejected. One gateway runs on one server. The cost is that a restart logs everyone out.
- **`SameSite=Strict` for the session cookie**: rejected. The browser wouldn't send it on the way back from Keycloak, and the login couldn't be matched to its start. `Lax` plus the CSRF token covers writes.
- **Spring's ready-made Keycloak logout**: rejected. It sends the browser to Keycloak with the ID token in the URL.

- **Service discovery (Eureka)**: rejected. Everything runs on one server's Docker network, whose DNS already resolves a service's name.
- **The reactive gateway (Server WebFlux)**: rejected. Every other service is a servlet application on `libs:platform`, and virtual threads make waiting on a service cheap here too.
- **Combining several services' answers in the gateway**: rejected. That is processing, not routing, and ties the gateway to their payloads.
- **Retrying a failed request in the gateway**: rejected. After a timeout the gateway can't tell whether the money moved. The client can repeat a request safely with its `Idempotency-Key`; the gateway doesn't know which requests are safe.

## Consequences

- A service's own answer, errors included, passes through unchanged, except that a `Location` of `/v1/…` becomes `/api/v1/…`, the path a client can follow. When there is none, the gateway answers by what may have happened: no connection is a 503 `TEMPORARILY_UNAVAILABLE` (nothing was carried out, try again); a timeout is a 504 `GATEWAY_TIMEOUT` and a broken connection a 502 `BAD_GATEWAY` (it may have been carried out, repeat it with the same key).
- One timeout covers every service: 15s, longer than the 10s payment-service may take to start a top-up. It must stay longer.
- Stripe's two webhook paths are forwarded without a token, byte for byte. payment-service checks Stripe's signature over the exact body.
- A new endpoint under a prefix that is already listed needs no gateway change. A new prefix does.
- The trace starts at the gateway. It logs each request's method, path, status and duration, never headers, the query string or a body.
- Every client request passes through one more hop and one more thing that can be down.
