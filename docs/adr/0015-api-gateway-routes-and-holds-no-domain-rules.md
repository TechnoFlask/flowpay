# Clients call one API gateway, which routes and holds no domain rules

Five services listen on five addresses, and a client had to know them all. `gateway-service` is the one address instead: Spring Cloud Gateway (the servlet variant, Server WebMVC), forwarding each path to the service that owns it. `/api/v1/transfers` at the gateway is `/v1/transfers` at wallet-service. Only listed paths are forwarded; anything else is a 404.

The test for whether a job belongs in the gateway: **does it need to know what a Transfer or a Wallet is?** If it does, it stays in the service. Routing, token checks, rate limits, timeouts, tracing and request logs don't. Transfer limits do.

The gateway is not a security boundary. It refuses a request without a valid token, and one to a staff path without its role, but every service still checks both itself (ADR-0009, ADR-0010).

## Considered Options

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
