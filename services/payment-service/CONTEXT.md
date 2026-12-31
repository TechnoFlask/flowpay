# Payment

Moves money between FlowPay and outside payment providers. In M3 that is card top-ups through Stripe: a Customer pays by card and the money lands in their Wallet. Payment never holds money itself; it asks Wallet, which alone owns money (ADR-0001), to credit the Wallet.

## Language

**Top-up**:
A Customer's payment by card that funds their Wallet. Run as a saga by a Temporal workflow whose id is the Top-up id (ADR-0013). On the Wallet side it becomes a Funding, with the same id. At least ₹100, in the Wallet's currency.
_Avoid_: deposit, load, recharge

**Top-up state**:
Where a Top-up is in its story with the card: Created → Refused, Failed, or Awaiting Payment → Paid → Funded, or Awaiting Payment → Cancelled. When the Wallet declines after the card was charged: Paid → Refunding → Refunded, Refund Failed or Disputed; Refunded can still become Refund Failed, and Refund Failed becomes Refunded Manually. Its Funding's status (Pending, Completed, Declined, Cancelled) is the separate ledger side of the story.

**Wallet decline reason**:
Wallet's decline code whenever Wallet said no: before the charge (Refused) or after it (the refund states). One reason is ours: `PAYMENT_FUNDING_FAILED`, when funding the Wallet broke for good after the charge. Shown to the Customer as `walletDeclineReason`.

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

**Refunding**:
The card was charged, Wallet declined the Funding (the Wallet froze, the Balance Cap filled meanwhile) or funding it broke for good (a bug), and the money is on its way back to the card. The only compensation once a card is charged; Wallet being down is retried, never refunded.
_Avoid_: Reversing, Charging back (a chargeback is the Customer's bank's dispute, not our refund)

**Refunded**:
Stripe says the refund succeeded. Not quite final: a card's bank can still return it, up to 30 days later, and then the Top-up becomes Refund Failed.

**Refund Failed**:
The refund came back to our Stripe balance (a closed or lost card, the bank declining it), was cancelled from Stripe's dashboard, or Stripe wouldn't make it. We owe the Customer; they see `PAYMENT_REFUND_FAILED`, "contact support". Stripe's own reason is for the operator only.

**Refund Needs Attention**:
The refund broke in a way nobody planned for (a bug, a broken invariant), so the workflow holds the Top-up for an operator instead of closing on it, alerting every day. The Customer sees `PAYMENT_REFUND_FAILED`, "contact support", as for a Refund Failed. `ops` either retries the refund once the cause is fixed (`POST /v1/ops/top-ups/{id}/refund-retry`; back to Refunding) or pays the Customer by hand (`POST /v1/ops/top-ups/{id}/manual-settlement`; Refunded Manually).
_Avoid_: Stuck, Errored

**Refunded Manually**:
An operator (`ops`) recorded that a Customer whose refund failed, or was held for attention, was paid back outside Stripe: who recorded it, and the payment's own reference (the bank transfer's). Refused while Stripe has a refund of its own that succeeded or is pending, so nobody is paid twice; and a second settlement with another reference is refused, so a second transfer is noticed.

**Recover (a Top-up)**:
Bringing back a Top-up whose workflow died: failed by a bug or an inconsistency (which alerts at once), or terminated by hand. A crash or an outage only pauses a workflow, so those need nothing. `ops` fixes the cause, then calls `POST /v1/ops/top-ups/{id}/recover`; Temporal resets the workflow to the step it stopped at and it carries on, whatever the Top-up's state. It comes before Wallet's cancel of a stale Funding, which is the last resort. Not possible once Temporal has forgotten the workflow: the Reconciliation then finds the Top-up.
_Avoid_: Retry (that is a held refund's), Restart

**Disputed (Top-up)**:
The Customer disputed the charge with their bank before we could refund it, so no refund was made: the dispute is already bringing the money back. Nobody pays the Customer by hand.

**Dispute**:
The Customer's bank challenging a Top-up's charge. Stripe takes the disputed amount from our balance the day it opens; the issuer then decides for us (Won, the money comes back) or for the Customer (Lost). Payment records it and runs its workflow; Wallet holds what the Customer still has of the money meanwhile. A dispute whose charge is no Top-up of ours is not recorded: a human handles it.
_Avoid_: Chargeback (that is the money movement a dispute causes), Disputed (that is a Top-up state)

**Dispute status**:
Our words for Stripe's ten: Inquiry (the issuer only asked; no money moved, nothing is held) → Open (a chargeback) → Won or Lost; Inquiry → Dropped (ended with no chargeback). Lost can still become Won, a late win, which only alerts a human. Won and Lost are recorded after their money has moved.

**Shortfall**:
The part of a disputed amount the hold couldn't cover: what the Customer had already spent, and anything disputed beyond what the Top-up brought in, which is never taken from the Customer's other money without asking them. Exposure, not debt, while the dispute is open; on a loss a human handles it. Unknown until the hold has run.

**Money step held for an operator (Dispute)**:
Wallet refused a dispute's hold, release or forfeit for good: Payment and Wallet disagree about the money, a bug, never business. The workflow waits for `ops`, alerting every day. Once the data is fixed they retry the step (`POST /v1/ops/disputes/{id}/money-step-retry`); if they settled the money by hand they skip it (`POST /v1/ops/disputes/{id}/money-step-skip`), and the dispute carries on without it.

**Reconciliation**:
The nightly comparison of one day's money movements at Stripe (charges, refunds, dispute movements) with our Top-ups and Disputes, both ways, each matched by its own id. It only reports; it never corrects. On our side it reads the Top-ups and Disputes created or changed that day. A day is an India calendar day, checked twice: its first look the night after, its second look a night later. A look that fails is tried again up to three times over a few hours before a human is told.
_Avoid_: Settlement (that is Stripe paying out to our bank)

**Finding**:
One disagreement the reconciliation found for a day: Unknown (Stripe moved money for something we have no record of), Unexpected (our record's state says that money shouldn't have moved), Missing (our record says it moved, Stripe doesn't), Not Funded (the card was charged and the Top-up is still Paid, so its Wallet has nothing), or a different amount or status. In flight on the first look if a record is still moving; then a mismatch. Open while found; Cleared when a later complete run stops finding it; Resolved when a human writes what happened.

**Client secret**:
Stripe's key for confirming one PaymentIntent in the browser. Shown only to the Top-up's owner while it awaits payment; FlowPay never stores it.

## Relationships

- **Payment → Wallet**: the Top-up workflow calls Wallet's activities (`contracts.activities.wallet`) on Wallet's task queue. No HTTP between them.
- **Dispute → Top-up**: a Dispute belongs to exactly one Top-up, found by the charge's PaymentIntent. A Top-up may have several.
- **Reconciliation → Top-up, Dispute**: reads them through ports each feature implements (`TopUpRecords`, `DisputeRecords`), never their tables.
- **Dispute → other services**: a Dispute reaching OPEN, WON or LOST publishes `DisputeOpened`, `DisputeWon` or `DisputeLost` (`contracts.events.payment`) through the outbox, on `flowpay.payment.dispute`, keyed by its Top-up. Inquiries and dropped disputes publish nothing.
- **Top-up → other services**: a Top-up reaching REFUNDED publishes `TopUpRefunded` through the outbox, on `flowpay.payment.top-up`, keyed by the Top-up. Its other outcomes come from Wallet, as its Funding's events; one paid back by hand publishes nothing.
