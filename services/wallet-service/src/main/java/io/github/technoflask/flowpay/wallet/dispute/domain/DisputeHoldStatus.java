package io.github.technoflask.flowpay.wallet.dispute.domain;

/**
 * Same values as {@code ck_dispute_hold_status}: what happened to the held money. HELD resolves
 * once, into RELEASED (the dispute was won, the money went back to the Main Balance) or FORFEITED
 * (it was lost, the money went to Funding Clearing). The two outcomes move money differently, so a
 * retry must know which one ran.
 */
public enum DisputeHoldStatus {
    HELD,
    RELEASED,
    FORFEITED
}
