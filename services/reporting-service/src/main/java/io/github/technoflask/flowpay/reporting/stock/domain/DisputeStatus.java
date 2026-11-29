package io.github.technoflask.flowpay.reporting.stock.domain;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * Where a dispute stands, as far as the counts go, ranked so that a status only ever moves up: OPEN
 * &lt; LOST &lt; WON. A late win moves LOST to WON, and nothing moves a dispute back, whatever
 * order its events arrive in.
 *
 * <p>Each rank is written here by hand and stable, never derived from the declaration order ({@link
 * #ordinal()}): adding or reordering a status must not change any rank.
 */
@Getter
@RequiredArgsConstructor
public enum DisputeStatus {
    OPEN(1),
    LOST(2),
    WON(3);

    private final int rank;
}
