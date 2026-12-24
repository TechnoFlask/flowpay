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

## Considered Options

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
