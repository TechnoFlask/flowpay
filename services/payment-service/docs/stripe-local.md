# Stripe test mode, locally

How to run card top-ups end to end on your machine (#56): payment-service against your own Stripe
account in **test mode**, with Stripe's webhooks forwarded to localhost. No real card is ever
charged, and no key is ever committed.

## 1. Keys

In the Stripe dashboard, switch to **Test mode**, then **Developers → API keys**:

- the **secret key** `sk_test_…`: payment-service's, exported in the shell that runs it;
- the **publishable key** `pk_test_…`: the client's. In Bruno it is the `local` environment's
  secret variable `stripePublishableKey` (Environment settings; secret variables stay out of the
  repo). The 3-D Secure page asks for it.

Bruno's **Admin → A dispute reaches the counts** also answers a dispute, the merchant's call, so it
needs the secret key too: the `local` environment's secret variable `stripeSecretKey`.

## 2. Forward webhooks

Install the [Stripe CLI](https://docs.stripe.com/stripe-cli) and log in once (`stripe login`).
payment-service has two endpoints, and each alerts on the other's event types (they are ticked
per endpoint in Stripe's dashboard), so forward each its own events, in two terminals. Both go to the
gateway (port 8080), the one address Stripe will know; it passes them to payment-service unchanged:

```bash
stripe listen --events payment_intent.succeeded,payment_intent.canceled,refund.updated,refund.failed --forward-to localhost:8080/webhooks/stripe
```

```bash
stripe listen --events charge.dispute.created,charge.dispute.updated,charge.dispute.closed --forward-to localhost:8080/webhooks/stripe/disputes
```

Both print the same signing secret `whsec_…` (it belongs to your CLI login, not to the process).
Stripe signs every forwarded event with it; payment-service verifies the signature on the raw body
and answers 500 to everything while it isn't set, so Stripe retries.

## 3. Run payment-service

```bash
export STRIPE_SECRET_KEY=sk_test_...
export STRIPE_WEBHOOK_SECRET=whsec_...
export STRIPE_DISPUTE_WEBHOOK_SECRET=$STRIPE_WEBHOOK_SECRET
./gradlew :services:payment-service:bootRun
```

`bootRun` uses the `local` profile: the payment window is **1 minute** (production: 5), so Bruno's
timeout case finishes quickly. For the 3-D Secure check by hand, give yourself time:
`export TOP_UP_PAYMENT_WINDOW=5m`. Anything under 5 minutes is refused outside the `local` and
`e2e` profiles, and anything under 10 seconds everywhere.

wallet-service, Temporal and the rest come from `infra/compose.yaml` as usual. Its `migrate-wallet`
job also applies `services/wallet-service/db/local`: smaller Limit Tier numbers (Balance Cap
₹10,000, ₹5,000 a top-up), so Bruno can fill a Wallet to its cap in one run. wallet-service refuses
to start on a database with those numbers outside `local` and `e2e`.

## 4. Bruno

Run **Top-ups**, then **Money**. Bruno confirms payments the way Stripe.js does, with the
publishable key and the `client_secret`, using Stripe's test PaymentMethods:

| PaymentMethod | What Stripe does |
|---|---|
| `pm_card_visa` | Succeeds. FlowPay leaves 3-D Secure to Stripe (`automatic`), and this card needs none |
| `pm_card_visa_chargeDeclined` | Declined (`card_declined`); the PaymentIntent stays open for another card |
| `pm_card_createDispute` | Succeeds, then is disputed as fraudulent (`charge.dispute.created`, `needs_response`) |

**Admin** (M4) then checks that money reaches the admin summary: its disputed payment is closed by
updating the dispute with the evidence text `winning_evidence` (`losing_evidence` would lose it),
which in test mode closes it as won. That needs the dispute endpoint's `stripe listen` as well.

## 5. 3-D Secure, by hand

FlowPay requests 3-D Secure only when the card network, the issuer, a regulation (RBI's for Indian
cards) or a Radar rule asks for it (`request_three_d_secure=automatic`). Asking on every top-up
(`any`) made Stripe challenge even `pm_card_visa`, so no top-up could be paid without a browser. A
challenge needs a browser, so it is checked by hand, with a card that always demands one:

1. Serve the page: `cd services/payment-service/docs && python3 -m http.server 8090`.
2. In Bruno, run **3-D Secure check (by hand) → Start a top-up**, and copy the `clientSecret`.
3. Open <http://localhost:8090/3ds-check.html>, paste the publishable key and the `client_secret`,
   **Show the card form**, enter `4000 0000 0000 3220` (any future expiry, any CVC), **Pay**.
4. Stripe's test authentication page opens: **Complete**. The page says `succeeded`.
5. In Bruno, run **Await FUNDED (3-D Secure)**.

Choosing **Fail** instead leaves the PaymentIntent open, like a declined card; the top-up times out
and is CANCELLED.
