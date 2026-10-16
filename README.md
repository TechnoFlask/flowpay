# FlowPay

[![CI](https://github.com/TechnoFlask/flowpay/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/TechnoFlask/flowpay/actions/workflows/ci.yml)

## Build

Requires JDK 25 (Temurin).

```sh
./gradlew build
```

The local infrastructure stack (Docker Compose) is described in [infra/README.md](infra/README.md). Bounded contexts are mapped in [CONTEXT-MAP.md](CONTEXT-MAP.md); architecture decisions are in [docs/adr](docs/adr).
