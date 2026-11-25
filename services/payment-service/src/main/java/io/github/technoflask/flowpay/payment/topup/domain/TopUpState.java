package io.github.technoflask.flowpay.payment.topup.domain;

import java.util.Set;

/**
 * Where a Top-up is in its story with the card and Stripe (S-19.4). Its Funding's status in
 * wallet-service is a separate fact: what happened in the ledger (S-16.7).
 *
 * <p>The transition table ({@link #next}): each state lists the states it may move to, so a move
 * the design never allowed fails in code, before the database's guard ({@code WHERE state = :from})
 * catches a race. Same values as {@code ck_top_up_state}.
 *
 * <pre>
 * CREATED ─▶ REFUSED
 *    ├─▶ FAILED
 *    └─▶ AWAITING_PAYMENT ─▶ PAID ─▶ FUNDED
 *              │              └─▶ REFUNDING ─▶ REFUNDED ─▶ REFUND_FAILED ─▶ REFUNDED_MANUALLY
 *              │                      ├─▶ REFUND_FAILED
 *              │                      └─▶ DISPUTED
 *              └─▶ CANCELLED
 *
 * PAID, REFUNDING ─▶ REFUND_NEEDS_ATTENTION ─▶ REFUNDING (retried)
 *                                └─▶ REFUNDED_MANUALLY
 * </pre>
 *
 * <p>The refund states (#53, S-21) are the compensation for a card that was charged while the
 * Wallet declined the Funding. REFUNDED isn't final: a card refund can still fail weeks later
 * (S-21.6). REFUND_NEEDS_ATTENTION is where a refund that broke waits for a human (S-21.14).
 */
public enum TopUpState {

    /** FUNDED: the money is in the Wallet's Main Balance. */
    FUNDED,

    /**
     * REFUNDED_MANUALLY: the refund failed and a human paid the Customer outside Stripe (S-21.9).
     */
    REFUNDED_MANUALLY,

    /**
     * REFUND_FAILED: the money came back to our Stripe balance, or Stripe wouldn't refund at all.
     * We owe the Customer; a human pays them some other way (S-21.3).
     */
    REFUND_FAILED,

    /**
     * REFUNDED: Stripe says the refund succeeded. Not final: the card's bank can still return it,
     * up to 30 days later (S-21.6).
     */
    REFUNDED,

    /**
     * DISPUTED: the Customer disputed the charge with their bank before we could refund it, so no
     * refund is made: the dispute is already bringing the money back (S-21.5, #54).
     */
    DISPUTED,

    /**
     * REFUNDING: the card was charged, the Wallet declined the Funding, and the money is on its way
     * back to the card (S-21.1).
     */
    REFUNDING,

    /** PAID: the card is charged; the Wallet is not credited yet. */
    PAID,

    /**
     * CANCELLED: nobody paid in time (or the PaymentIntent was cancelled at Stripe); Stripe
     * confirmed the cancel and the Funding's reservation is released (S-20.7). No money moved.
     */
    CANCELLED,

    /** AWAITING_PAYMENT: a PaymentIntent exists; the Customer has not paid yet. */
    AWAITING_PAYMENT,

    /**
     * FAILED: we couldn't create the PaymentIntent, for a reason that is our fault (S-20.5). No
     * card was charged, and the Funding's reservation is released.
     */
    FAILED,

    /**
     * REFUSED: Open Funding said no (a frozen Wallet, a limit) before any card was charged. Not a
     * card decline: a declined card leaves the Top-up awaiting payment, and the Customer can try
     * another card.
     */
    REFUSED,

    /** CREATED: the request is recorded; the workflow has not opened the Funding yet. */
    CREATED,

    /**
     * REFUND_NEEDS_ATTENTION: the refund broke in a way nobody planned for (S-21.14). The workflow
     * holds it, alerting daily, until an operator retries it (back to REFUNDING) or pays the
     * Customer by hand (REFUNDED_MANUALLY). The Customer sees "contact support", as for a failed
     * refund.
     */
    REFUND_NEEDS_ATTENTION;

    public boolean canMoveTo(TopUpState target) {
        return next().contains(target);
    }

    /** No transition leaves it: the Top-up's story is over. */
    public boolean isFinal() {
        return next().isEmpty();
    }

    /**
     * Its workflow may be holding a broken refund for an operator (S-21.14):
     * REFUND_NEEDS_ATTENTION, or a state it can be held from, since marking the row is best effort.
     * Only the workflow knows for sure, so these are the states where it is asked.
     */
    public boolean mayHoldRefund() {
        return this == REFUND_NEEDS_ATTENTION || canMoveTo(REFUND_NEEDS_ATTENTION);
    }

    /**
     * The table itself. A switch, not a constructor argument: REFUNDING and REFUND_NEEDS_ATTENTION
     * lead to each other, and an enum constant can't name one declared after it. Exhaustive, so a
     * new state doesn't compile until its moves are decided.
     */
    private Set<TopUpState> next() {
        return switch (this) {
            case CREATED -> Set.of(REFUSED, FAILED, AWAITING_PAYMENT);
            case AWAITING_PAYMENT -> Set.of(PAID, CANCELLED);
            case PAID -> Set.of(FUNDED, REFUNDING, REFUND_NEEDS_ATTENTION);
            case REFUNDING -> Set.of(REFUNDED, REFUND_FAILED, DISPUTED, REFUND_NEEDS_ATTENTION);
            case REFUND_NEEDS_ATTENTION -> Set.of(REFUNDING, REFUNDED_MANUALLY);
            case REFUNDED -> Set.of(REFUND_FAILED);
            case REFUND_FAILED -> Set.of(REFUNDED_MANUALLY);
            case REFUSED, FAILED, CANCELLED, FUNDED, DISPUTED, REFUNDED_MANUALLY -> Set.of();
        };
    }

    /**
     * The start has its final answer: refused, failed, or past the payment window. Only CREATED and
     * AWAITING_PAYMENT still need the workflow to answer a repeated request.
     */
    public boolean isPastStart() {
        return this != CREATED && this != AWAITING_PAYMENT;
    }
}
