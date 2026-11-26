package io.github.technoflask.flowpay.reporting.stock.domain;

import java.util.Arrays;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * Where a dispute stands, as far as the counts go, ranked so that a status only ever moves up: OPEN
 * &lt; LOST &lt; WON. A late win moves LOST to WON, and nothing moves a dispute back, whatever
 * order its events arrive in.
 *
 * <p>The rank is what the {@code dispute} table stores, so each one is written here by hand, never
 * taken from {@link #ordinal()}: adding or reordering a status must not change what a stored row
 * means.
 */
@Getter
@RequiredArgsConstructor
public enum DisputeStatus {
    OPEN(1),
    LOST(2),
    WON(3);

    private final int rank;

    /**
     * @throws IllegalArgumentException if no status has that rank
     */
    public static DisputeStatus ofRank(int rank) {
        return Arrays.stream(values())
                .filter(status -> status.rank == rank)
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("No dispute status ranks " + rank));
    }
}
