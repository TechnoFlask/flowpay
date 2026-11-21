package io.github.technoflask.flowpay.payment.topup.domain;

import java.util.Set;

/**
 * Where a Top-up is in its story with the card and Stripe (S-19.4). Its Funding's status in
 * wallet-service is a separate fact: what happened in the ledger (S-16.7).
 *
 * <p>The transition table: each state lists the states it may move to, so a move the design never
 * allowed fails in code, before the database's guard ({@code WHERE state = :from}) catches a race.
 * Same values as {@code ck_top_up_state}.
 *
 * <pre>
 * CREATED ─▶ REFUSED
 *    ├─▶ FAILED
 *    └─▶ AWAITING_PAYMENT ─▶ PAID ─▶ FUNDED
 *              │              └─▶ REFUNDING ─▶ REFUNDED ─▶ REFUND_FAILED ─▶ REFUNDED_MANUALLY
 *              │                      ├─▶ REFUND_FAILED
 *              │                      └─▶ DISPUTED
 *              └─▶ CANCELLED
 * </pre>
 *
 * <p>The refund states (#53, S-21) are the compensation for a card that was charged while the
 * Wallet declined the Funding. REFUNDED isn't final: a card refund can still fail weeks later
 * (S-21.6).
 */
public enum TopUpState {

    /** FUNDED: the money is in the Wallet's Main Balance. */
    FUNDED(Set.of()),

    /**
     * REFUNDED_MANUALLY: the refund failed and a human paid the Customer outside Stripe (S-21.9).
     */
    REFUNDED_MANUALLY(Set.of()),

    /**
     * REFUND_FAILED: the money came back to our Stripe balance, or Stripe wouldn't refund at all.
     * We owe the Customer; a human pays them some other way (S-21.3).
     */
    REFUND_FAILED(Set.of(REFUNDED_MANUALLY)),

    /**
     * REFUNDED: Stripe says the refund succeeded. Not final: the card's bank can still return it,
     * up to 30 days later (S-21.6).
     */
    REFUNDED(Set.of(REFUND_FAILED)),

    /**
     * DISPUTED: the Customer disputed the charge with their bank before we could refund it, so no
     * refund is made: the dispute is already bringing the money back (S-21.5, #54).
     */
    DISPUTED(Set.of()),

    /**
     * REFUNDING: the card was charged, the Wallet declined the Funding, and the money is on its way
     * back to the card (S-21.1).
     */
    REFUNDING(Set.of(REFUNDED, REFUND_FAILED, DISPUTED)),

    /** PAID: the card is charged; the Wallet is not credited yet. */
    PAID(Set.of(FUNDED, REFUNDING)),

    /**
     * CANCELLED: nobody paid in time (or the PaymentIntent was cancelled at Stripe); Stripe
     * confirmed the cancel and the Funding's reservation is released (S-20.7). No money moved.
     */
    CANCELLED(Set.of()),

    /** AWAITING_PAYMENT: a PaymentIntent exists; the Customer has not paid yet. */
    AWAITING_PAYMENT(Set.of(PAID, CANCELLED)),

    /**
     * FAILED: we couldn't create the PaymentIntent, for a reason that is our fault (S-20.5). No
     * card was charged, and the Funding's reservation is released.
     */
    FAILED(Set.of()),

    /**
     * REFUSED: Open Funding said no (a frozen Wallet, a limit) before any card was charged. Not a
     * card decline: a declined card leaves the Top-up awaiting payment, and the Customer can try
     * another card.
     */
    REFUSED(Set.of()),

    /** CREATED: the request is recorded; the workflow has not opened the Funding yet. */
    CREATED(Set.of(REFUSED, FAILED, AWAITING_PAYMENT));

    // Declared after the states they point to: an enum constant can't name a later one.
    private final Set<TopUpState> next;

    TopUpState(Set<TopUpState> next) {
        this.next = next;
    }

    public boolean canMoveTo(TopUpState target) {
        return next.contains(target);
    }

    /** No transition leaves it: the Top-up's story is over. */
    public boolean isFinal() {
        return next.isEmpty();
    }

    /**
     * The start has its final answer: refused, failed, or past the payment window. Only CREATED and
     * AWAITING_PAYMENT still need the workflow to answer a repeated request.
     */
    public boolean isPastStart() {
        return this != CREATED && this != AWAITING_PAYMENT;
    }
}
