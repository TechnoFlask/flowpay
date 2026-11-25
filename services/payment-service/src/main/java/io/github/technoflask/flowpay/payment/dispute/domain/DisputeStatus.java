package io.github.technoflask.flowpay.payment.dispute.domain;

import java.util.Set;

/**
 * Where a dispute stands, in our words rather than Stripe's ten statuses (S-22.6): the code only
 * asks whether money is at stake and whether it has been decided. The Stripe adapter maps them:
 * {@code warning_needs_response}, {@code warning_under_review} → INQUIRY; {@code needs_response},
 * {@code under_review}, {@code appeal_*} → OPEN; {@code won} → WON; {@code lost} → LOST; {@code
 * warning_closed}, {@code prevented} → DROPPED. Same values as {@code ck_dispute_status}.
 *
 * <pre>
 * INQUIRY ─▶ OPEN ─▶ WON
 *    │         └───▶ LOST ─▶ WON (a late win, S-22.5)
 *    └─▶ DROPPED
 * </pre>
 */
public enum DisputeStatus {

    /** The issuer asked questions; no money has left us, so nothing is held. */
    INQUIRY,

    /** A chargeback: Stripe has taken the money, and we hold what the Customer still has. */
    OPEN,

    /** Decided for us: Stripe gave the money back. */
    WON,

    /** Decided against us. Stripe may still reverse it into a late win. */
    LOST,

    /** An inquiry that ended with no chargeback, neither won nor lost. */
    DROPPED;

    public boolean canMoveTo(DisputeStatus target) {
        return next().contains(target);
    }

    /**
     * Decided: WON, LOST or DROPPED. LOST is closed although a late win can still leave it; that
     * move only alerts, with no money (S-22.5).
     */
    public boolean isClosed() {
        return this == WON || this == LOST || this == DROPPED;
    }

    /**
     * A switch, so a new status doesn't compile until its moves are decided. Any move not listed
     * (WON → LOST, a closed status back to open) changes nothing and alerts (S-22.5).
     */
    private Set<DisputeStatus> next() {
        return switch (this) {
            case INQUIRY -> Set.of(OPEN, DROPPED);
            case OPEN -> Set.of(WON, LOST);
            case LOST -> Set.of(WON);
            case WON, DROPPED -> Set.of();
        };
    }
}
