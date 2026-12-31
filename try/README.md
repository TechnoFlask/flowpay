# Try FlowPay, and try to break it

Everything runs on your own computer, in Docker. No real money is involved anywhere.

## You need

- Linux or macOS, with 8 GB of memory (16 is comfortable) and about 15 GB of disk
- Docker 25 or newer with Compose 2.24 or newer, and Git
- A free [Stripe](https://dashboard.stripe.com/register) account, for its two **test** keys. Use your own: with somebody else's, you would get each other's payments.

## Start

Clone this repository:

```sh
git clone https://github.com/TechnoFlask/flowpay.git
cd flowpay
```

The program that does the rest is in this folder, written in Go. Docker can compile it, so you don't need Go yourself:

```sh
docker run --rm --user "$(id -u):$(id -g)" -v "$PWD/try:/try" -w /try \
  -e HOME=/tmp -e GOOS="$(uname -s | tr A-Z a-z)" -e CGO_ENABLED=0 \
  golang:1.27 go build -buildvcs=false -o try .
```

Then start it, now and every time after:

```sh
./try/try
```

With Go 1.27 installed, `go run -C try .` does both.

It checks your computer, asks for the Stripe keys, fetches the web app's repository next to this one, compiles everything and starts it. The first time takes several minutes. Then FlowPay is at <http://localhost:4200>.

It also offers to let Harry Potter and ten others from Hogwarts move in. They sign up, have their identity checked, pay with test cards, send each other money and write down each other's names through the real pages and API, so what you see is what the system did.

## Break it

The control panel stops, kills and starts every part, shows its log, and suggests things to try. After changing code, press `b` on a service to compile and restart just that one.

What would be a bug:

- money that is gone, there twice, or in the wrong wallet
- a page that says something untrue, or stays stuck once everything runs again
- a part that doesn't recover by itself after what it needs is back

Press `i` to report one. It opens an issue with your versions and the state of every part filled in, and you read it before it is sent.

A service that is started while Kafka is stopped gives up and shows as crashed. That one is known: start it again after Kafka.

## By hand

The program only runs Docker Compose in this folder, so you can too:

```sh
docker compose ps
docker compose logs -f wallet-service
docker compose run --rm compile && docker compose up -d --build
docker compose down -v    # deletes everything. Without -v, wallets stay but their logins are gone.
```

Your keys and settings are in `try/.env`, which Git ignores.

## Where things are

| File | What it does |
|---|---|
| `compose.yaml` | The whole system, on top of the end-to-end test's |
| `main.go`, `look.go` | One screen at a time, background work, colours |
| `screen_*.go`, `logs.go` | What you see |
| `checks.go`, `stripe.go`, `settings.go` | Your computer, your keys, `try/.env` |
| `stack.go` | Every Docker command |
| `hogwarts.go` | The people and their story |
| `seed.go`, `customer.go` | Acts it out, as a browser would |
