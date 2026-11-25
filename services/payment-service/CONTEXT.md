# Payment

Moves money between FlowPay and outside payment providers. In M3 that is card top-ups through Stripe: a Customer pays by card and the money lands in their Wallet. Payment never holds money itself; it asks Wallet, which alone owns money (ADR-0001), to credit the Wallet.

## Language

**Top-up**:
A Customer's payment by card that funds their Wallet. Run as a saga by a Temporal workflow whose id is the Top-up id (ADR-0013). On the Wallet side it becomes a Funding, with the same id. At least ₹100, in the Wallet's currency.
_Avoid_: deposit, load, recharge

**Top-up state**:
Where a Top-up is in its story with the card: Created → Refused, Failed, or Awaiting Payment → Paid → Funded, or Awaiting Payment → Cancelled. Its Funding's status (Pending, Completed, Declined, Cancelled) is the separate ledger side of the story.

**Refused (Top-up)**:
Wallet said no when the Top-up asked to open its Funding (a frozen Wallet, a limit, the Balance Cap), before any card was charged. The reason is Wallet's decline code.
_Avoid_: Declined (reads as "the card was declined", which leaves a Top-up Awaiting Payment so the Customer can try another card)

**Failed (Top-up)**:
We couldn't start the payment, for a reason that is ours (Stripe refused our request or our key). No card was charged and the Funding's reservation is released. The Customer sees one code, `PAYMENT_TOP_UP_FAILED`, whatever the cause.
_Avoid_: Refused (that is Wallet's rules saying no), Cancelled

**Cancelled (Top-up)**:
Nobody paid within the payment window (5 minutes), or the PaymentIntent was cancelled at Stripe. Stripe confirmed the cancel before the Funding was released, so no card was charged.
_Avoid_: Expired, Abandoned

**Paid**:
Stripe charged the card; the Wallet is not credited yet.

**Funded**:
The money is in the Wallet's Main Balance. The Top-up's story is over.

**Client secret**:
Stripe's key for confirming one PaymentIntent in the browser. Shown only to the Top-up's owner while it awaits payment; FlowPay never stores it.

## Relationships

- **Payment → Wallet**: the Top-up workflow calls Wallet's activities (`contracts.activities.wallet`) on Wallet's task queue. No HTTP between them.
