# FlowPay

[![CI](https://github.com/TechnoFlask/flowpay/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/TechnoFlask/flowpay/actions/workflows/ci.yml)

## Build

Requires JDK 25 (Temurin) and a running Docker: jOOQ classes are generated from each service's Flyway migrations applied to a throwaway Postgres container (ADR-0008).

```sh
./gradlew build
```

The local infrastructure stack (Docker Compose) is described in [infra/README.md](infra/README.md). Bounded contexts are mapped in [CONTEXT-MAP.md](CONTEXT-MAP.md); architecture decisions are in [docs/adr](docs/adr).
