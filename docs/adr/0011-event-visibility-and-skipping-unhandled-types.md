# Internal and public events share an aggregate's topic, and consumers skip event types they don't handle

A context publishes some events only for itself (for example kyc-service triggers verification by consuming its own `KycApplicationSubmitted`). We keep such events **internal** by not publishing their contracts in `libs/contracts`; they live in the producing service. They still go through the outbox to the aggregate's single topic (one topic per aggregate type), next to the public events, rather than to a separate internal topic.

A separate topic would hide internal events completely, but it buys little. Consumers must skip event types they don't handle in any case, because a topic carries public events that a given consumer doesn't need (wallet-service sees `KycRejected`). Ordering between internal and public events needs no Kafka guarantee either: no consumer reads both kinds, and causality already orders them (`KycVerified` can't exist before `KycApplicationSubmitted` is processed). The ordering that matters, between public lifecycle events of one aggregate, is kept by sharing a topic and keying by aggregate ID.

## Consequences

- A consumer **skips** (acknowledges and ignores) an event whose `ce_type` it doesn't handle. Only an unknown **version** of a type it does handle is non-retryable and goes to the DLT. This refines issue #8, which sent every unknown event to the DLT.
- Making an internal event public later means moving its contract into `libs/contracts`. Its topic stays the same.
- Nothing stops another context from consuming an internal event. Keeping its contract out of `libs/contracts` is the only safeguard.
