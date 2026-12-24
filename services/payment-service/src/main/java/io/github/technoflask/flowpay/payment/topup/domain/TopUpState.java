package io.github.technoflask.flowpay.payment.topup.domain;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumSet;
import java.util.Set;

/**
 * Where a Top-up is in its story with the card and Stripe. Its Funding's status in wallet-service
 * is a separate fact: what happened in the ledger.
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
 * <p>The refund states are the compensation for a card that was charged while the Wallet wasn't
 * funded. REFUNDED isn't final: a card refund can still fail weeks later. REFUND_NEEDS_ATTENTION is
 * where a refund that broke waits for a human.
 */
public enum TopUpState {

    /** CREATED: the request is recorded; the workflow has not opened the Funding yet. */
    CREATED,

    /**
     * REFUSED: Open Funding said no (a frozen Wallet, a limit) before any card was charged. Not a
     * card decline: a declined card leaves the Top-up awaiting payment, and the Customer can try
     * another card.
     */
    REFUSED,

    /**
     * FAILED: we couldn't create the PaymentIntent, for a reason that is our fault. No card was
     * charged. The Funding's reservation is released next, and may be briefly still held.
     */
    FAILED,

    /** AWAITING_PAYMENT: a PaymentIntent exists; the Customer has not paid yet. */
    AWAITING_PAYMENT,

    /**
     * CANCELLED: nobody paid in time (or the PaymentIntent was cancelled at Stripe), and Stripe
     * confirmed the cancel. No money moved. The Funding's reservation is released next, and may be
     * briefly still held.
     */
    CANCELLED,

    /** PAID: the card is charged; the Wallet is not credited yet. */
    PAID,

    /** FUNDED: the money is in the Wallet's Main Balance. */
    FUNDED,

    /**
     * REFUNDING: the card was charged, the Wallet wasn't funded, and the money is on its way back
     * to the card.
     */
    REFUNDING,

    /**
     * REFUND_NEEDS_ATTENTION: the refund broke in a way nobody planned for. The workflow holds it,
     * alerting daily, until an operator retries it (back to REFUNDING) or pays the Customer by hand
     * (REFUNDED_MANUALLY). The Customer sees "contact support", as for a failed refund.
     */
    REFUND_NEEDS_ATTENTION,

    /**
     * DISPUTED: the Customer disputed the charge with their bank before we could refund it, so no
     * refund is made: the dispute is already bringing the money back.
     */
    DISPUTED,

    /**
     * REFUNDED: Stripe says the refund succeeded. Not final: the card's bank can still return it,
     * up to 30 days later. The workflow has ended by then, so Stripe's webhook records it.
     */
    REFUNDED,

    /**
     * REFUND_FAILED: the money came back to our Stripe balance, or Stripe wouldn't refund at all.
     * We owe the Customer; a human pays them some other way.
     */
    REFUND_FAILED,

    /** REFUNDED_MANUALLY: the refund failed and a human paid the Customer outside Stripe. */
    REFUNDED_MANUALLY;

    public boolean canMoveTo(TopUpState target) {
        return next().contains(target);
    }

    /** No transition leaves it: the Top-up's story is over. */
    public boolean isFinal() {
        return next().isEmpty();
    }

    /**
     * It is {@code earlier}, or a state that can follow it in the table, so the news that led to
     * {@code earlier} is no surprise here. Not "further along a line": FUNDED and REFUNDED both
     * follow PAID, and neither follows the other.
     */
    public boolean isAtOrAfter(TopUpState earlier) {
        // Remembers what it has seen: REFUNDING and REFUND_NEEDS_ATTENTION lead to each other.
        Set<TopUpState> seen = EnumSet.of(earlier);
        Deque<TopUpState> toVisit = new ArrayDeque<>(seen);
        while (!toVisit.isEmpty()) {
            for (TopUpState state : toVisit.remove().next()) {
                if (seen.add(state)) {
                    toVisit.add(state);
                }
            }
        }
        return seen.contains(this);
    }

    /**
     * Its workflow may be holding a broken refund for an operator: REFUND_NEEDS_ATTENTION, or a
     * state it can be held from, since marking the row is best effort. Only the workflow knows for
     * sure, so these are the states where it is asked.
     */
    public boolean mayHoldRefund() {
        return this == REFUND_NEEDS_ATTENTION || canMoveTo(REFUND_NEEDS_ATTENTION);
    }

    /**
     * The table itself. A switch, not a constructor argument: an enum constant can't name one
     * declared after it. Exhaustive, so a new state doesn't compile until its moves are decided.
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
