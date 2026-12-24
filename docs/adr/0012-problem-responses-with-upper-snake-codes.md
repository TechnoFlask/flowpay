# Error responses are RFC 9457 problems with an UPPER_SNAKE code that clients branch on

Every error a service returns is an RFC 9457 `application/problem+json` body. Statuses are too coarse for clients to act on: kyc-service answers three different refusals with 409. So each problem carries a stable, machine-readable `code`, and clients branch on the code, never on the status or the human-readable `detail`.

Codes are UPPER_SNAKE (`[A-Z][A-Z0-9]*(_[A-Z0-9]+)*`, for example `KYC_APPLICATION_OPEN`), the same style as the domain's enum-like codes (Rejection Reasons such as `DUPLICATE_PAN`), so a code reads the same in the API, the events and the code. Codes are part of the API contract: renaming one is a breaking change.

## Consequences

- `type` is derived from the code (`urn:flowpay:problem:<CODE>`), so a problem names its code twice; clients use `code`.
- The platform owns the generic codes: `UNAUTHENTICATED`, `ACCESS_DENIED`, `NOT_FOUND`, `VALIDATION_FAILED`, `TEMPORARILY_UNAVAILABLE` (503 with `Retry-After`, ADR-0006) and `INTERNAL_ERROR`, plus `HTTP_<status>` for a status Spring answers on its own. Idempotent endpoints add `IDEMPOTENCY_KEY_MISSING` and `IDEMPOTENCY_KEY_INVALID` (400) and `IDEMPOTENCY_KEY_REUSED` (422). The gateway adds `GATEWAY_TIMEOUT` (504) and `BAD_GATEWAY` (502) for a service that didn't answer (ADR-0015). Services add domain codes, prefixed by their context (`KYC_COOLDOWN`).
- `VALIDATION_FAILED` (422) lists each broken rule in `errors[]`, with a JSON pointer to the body field (`#/pan`) or the parameter name. A rule says what is wrong, never the value sent, because the value can be PII.
- The platform adds the request's `traceId` to every problem, so a support request can be matched to the logs.
- Another Customer's resource is a 404 `NOT_FOUND`, not a 403 (ADR-0010).
