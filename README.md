# FlowPay

[![CI](https://github.com/TechnoFlask/flowpay/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/TechnoFlask/flowpay/actions/workflows/ci.yml)

A digital wallet. People sign up, prove who they are, add money by card, and send it to each other's handle. The other side sees it arrive without reloading the page.

It is a personal project about the hard part of such a system: money must never be lost, doubled or put in the wrong place, whichever process dies and whenever it does. No real money is involved: identity checks are simulated, and Stripe runs in test mode.

https://github.com/user-attachments/assets/b57104af-4c8f-4e31-a732-c0d26c8784d5

*Harry, Neville and Dumbledore show you around in under three minutes. There is no sound.*

| | |
|---|---|
| **Services** | Java 25, Spring Boot 4.1, jOOQ, Flyway, PostgreSQL 18 |
| **Between them** | Kafka, Debezium, Temporal |
| **In front** | Caddy, Spring Cloud Gateway, Keycloak |
| **Web app** | Angular 22, Tailwind CSS 4, in [its own repository](https://github.com/TechnoFlask/flowpay-frontend) |
| **Watching it** | OpenTelemetry, with Grafana, Tempo, Loki and Prometheus |

**[Try it on your own computer](try/README.md)**: one program sets everything up with Docker, and lets some people from Hogwarts move in so there is something to look at.

## The system

![Architecture: browser, Caddy, Angular app, API gateway, five services with their own databases, Debezium, Kafka, Temporal, Stripe, Keycloak and Grafana](docs/images/architecture.svg)

**One address.** The browser only talks to Caddy, which serves the Angular app's files and passes everything else to the gateway. The gateway keeps the login: the browser gets a session cookie that scripts can't read, and the access token never leaves the server. The gateway knows nothing about money. The test for whether something belongs in it is *does it need to know what a transfer is?*

**Five services, five databases.** Each owns its data, and none reads another's tables or calls it over HTTP. Every service checks the token itself, so the gateway isn't what keeps strangers out.

| Service | What it does |
|---|---|
| [`kyc`](services/kyc-service/CONTEXT.md) | Checks who somebody is, and keeps the evidence encrypted |
| [`wallet`](services/wallet-service/CONTEXT.md) | Owns all money: wallets, limits, payments, and the double-entry ledger |
| [`payment`](services/payment-service/CONTEXT.md) | Deals with Stripe: top-ups, refunds, disputes |
| [`notification`](services/notification-service/CONTEXT.md) | Everyone's inbox, and the live events to open pages |
| [`reporting`](services/reporting-service/CONTEXT.md) | Daily numbers for admins, built from events, without personal data |

**Two ways to talk.** Something that *has happened* is an event: it goes through an outbox and Kafka to whoever cares. Something that *must happen in several places* is a saga: Temporal remembers how far it got.

## Sending money

![Sequence of a payment, from the sender's click to the recipient's page](docs/images/payment.svg)

The money, the answer and the event are written in **one database transaction**, so there is no moment at which one exists without the others.

- **Clicked twice, or the answer got lost?** The same `Idempotency-Key` gets the same answer. The money moves once.
- **Two people pay each other at the same instant?** Accounts are always locked in the same order, so they queue and never deadlock.
- **A crash right after the commit?** The event is already in the outbox. Debezium reads it from Postgres' own log and sends it on.
- **The event arrives twice?** Every consumer writes down what it has handled, in the same transaction as the work.
- **The live event carries no amount.** It only says "look again", so losing one does no harm: the page fetches the truth whenever it reconnects.

## Adding money by card

![Sequence of a top-up as a saga, with its refund path](docs/images/top-up.svg)

A top-up touches our wallet, our payment records and Stripe, and no transaction can span all three. So it is a saga that knows how to undo itself. If the card was charged and the wallet can't take the money, the card is refunded.

An outage never undoes anything. It is retried until it is over. Only a real "no" starts the way back.

## When things break

The parts were killed, frozen and cut off for real while money was moving, alone and in combinations. After 16,261 payments and 576 top-ups through all of that, every balance was exact.

| What stops | What happens |
|---|---|
| `wallet` in the middle of a payment | The app asks again with the same key and gets a definite answer |
| Kafka or Debezium | Payments go on. Events wait in the outbox and arrive later |
| `notification`, or its database | Its events wait on their topic. None is given up because of an outage |
| Temporal | People can still pay each other. Only new top-ups are refused, quickly |
| The identity registry | Applications wait and are asked about again. Nobody has to apply twice |
| A service that hangs | The gateway stops calling it after a few failures, and the others don't notice |

And in case something still slips through, the ledger checks itself every hour: every balance against its entries, and every entry against zero. It never corrects anything, as that would destroy the evidence. It alerts, and a person looks.

## Decisions

Everything that was hard to decide is written down with what was rejected and why. A few to start with:

- [Wallets and the ledger live in one service](docs/adr/0001-wallet-pots-and-ledger-in-one-service.md), because splitting them would turn every payment into a saga
- [Events leave through an outbox](docs/adr/0002-transactional-outbox-with-debezium.md), and what each outage has taught it since
- [Top-ups are a saga, orchestrated with Temporal](docs/adr/0013-top-up-saga-orchestrated-with-temporal.md)
- [The gateway routes and holds no domain rules](docs/adr/0015-api-gateway-routes-and-holds-no-domain-rules.md), with its sessions, rate limits and circuit breakers
- [Constraint violations are classified](docs/adr/0007-constraint-violation-categories.md), and the database's own messages are never logged

[All of them](docs/adr), and the [words each service uses](CONTEXT-MAP.md).

## Work on it

You need JDK 25 and a running Docker: the build applies each service's migrations to a throwaway Postgres and generates its jOOQ classes from the result.

```sh
./gradlew build
```

That also runs more than a thousand tests. The ones about money use a real Postgres and a real Kafka, not mocks.

| Folder | What is in it |
|---|---|
| `services` | The gateway and the five services |
| `libs` | What they share: event contracts, authorization rules, and the outbox, inbox and tracing |
| `infra` | [Everything around them](infra/README.md): Postgres, Kafka, Debezium, Keycloak, Temporal, Grafana |
| `e2e` | The end-to-end test, with every part in a container |
| `bruno` | Every API request, with [two walkthroughs](docs/demos.md) |
| `try` | The program that sets it all up |

## Why there is no live site

FlowPay runs in 16 containers, and a server big enough for them costs more every month than a personal project should. So there is the video at the top, and [a program that sets it all up](try/README.md) on your own computer.

To put it online, it would still need HTTPS in Caddy, backups, alerts that reach somebody, and containers that restart by themselves.
