# Service internals: rich domain, thin use cases, interfaces only where variation exists

Each service is organised by feature (`wallet/`, `transfer/`, `ledger/`, …), with role sub-packages inside each feature (`api/`, `usecase/`, `domain/`, `persistence/`). Business rules live on domain objects, and rules spanning several objects live in domain services and policies. Use cases only orchestrate. Controllers call exactly one use case. We rejected full ports-and-adapters with an interface for every dependency: an interface is introduced only where a second implementation is real or expected (Identity Registry, clock, event publishing). Repositories are concrete classes.

## Consequences

- The domain is plain Java with no Spring or jOOQ dependencies, so it is unit-tested without mocks. Use cases are integration-tested against a real Postgres (Testcontainers) instead of mocked repositories.
- Role sub-packages force classes to be `public`, so the compiler no longer guards the boundaries. ArchUnit rules enforce them instead (domain is free of Spring/jOOQ; only `persistence` touches generated jOOQ classes; `ledger` does not depend on `wallet`/`transfer`).
- Read-only views (e.g. Activity) bypass the domain model, since they protect no invariants: no aggregate is loaded, and each query maps straight into the view's records. A feature still never reads another feature's tables, view or not. It gets only what it logically needs, through a method: the consumer owns a narrow port and the feature that owns the data implements it (Limit's window totals, Activity's sources). The owner keeps its columns, statuses and visibility rules (who may see a Declined Transfer, which decline reason a sender is told) to itself.
