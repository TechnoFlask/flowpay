# Top-ups are a saga orchestrated with Temporal

A top-up moves real money from a Customer's card into their Wallet. It spans three systems that can't share a transaction: payment-service's own database, wallet-service (which alone owns money, ADR-0001) and Stripe. It also waits: minutes for the Customer to confirm the payment, and days for a refund's final state or weeks for a dispute's outcome. Each step can fail independently, and a process can crash between any two of them.

So a top-up is a saga, as ADR-0001 foresaw for the edges of the system, and it is orchestrated with Temporal. payment-service runs the top-up workflow; its workflow id is the top-up id. Each step that touches the outside world is an activity: creating the PaymentIntent, refunding, and the two wallet-service operations, Open Funding (check the Wallet and insert a PENDING Funding) and `FundWallet` (complete it). wallet-service runs its own Temporal worker on its own task queue for its activities, so the services talk through Temporal rather than HTTP. Stripe's webhooks become signals to the workflow; timeouts are workflow timers.

Choreography (each service reacting to the previous one's Kafka event, with a state table per step) was rejected: the flow's timers and long waits would be hand-built schedulers and polling, and the logic would be spread across handlers with no single place that says what a top-up does. A hand-rolled orchestrator was rejected for the same reason: it would rebuild durable timers, retries and history that Temporal already provides.

## Consequences

- Workflow code must be deterministic, because Temporal rebuilds a workflow's state by replaying its history: no `Clock`, `Instant.now()`, `UUID.randomUUID()`, random numbers or I/O in workflow code. Use `Workflow.currentTimeMillis()` and `Workflow.randomUUID()`; anything else goes in an activity.
- Workflows live for days (a refund's final state) or weeks (a dispute), so they outlive deployments. Every change to workflow code that could alter the command sequence of a running workflow is guarded with `Workflow.getVersion`. Until the first deployment no workflow is running anywhere, so such a change needs no guard yet; the recorded histories the replay tests use are recorded again instead.
- Activities run at least once. Each is idempotent: wallet-service's on the top-up id, Stripe calls with an idempotency key derived from the top-up id.
- Infrastructure failures are retried by Temporal's retry policy and alerted when they persist, never compensated. Compensation, a Stripe refund, follows a business result (a Declined Funding) or a funding step that broke for good (non-retryable: a bug or a broken invariant, alerted at once), since the Customer's card is charged either way.
- A workflow that dies (a broken step nothing compensates, or a termination by hand) is brought back with Temporal's Reset, from an `ops` endpoint: the new run replays what happened and calls the broken step again. It needs the workflow's history, so it can't help after Temporal's database is lost or the history has expired.
- The activity interfaces wallet-service implements are a shared contract in `libs/`, versioned like an API.
- Disputes get their own workflow per Stripe dispute, started with Signal-With-Start so its events can arrive in any order or twice.
- Temporal is a new piece of infrastructure: a server and its database in the local stack, workers in two services, and the Temporal test environment in tests.
- No saga is introduced inside wallet-service: ADR-0001's rule that internal money movement is one database transaction stands.
