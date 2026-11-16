package io.github.technoflask.flowpay.wallet.activity.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ActivityPositionTest {

    private static final Instant AT = Instant.parse("2026-11-13T10:15:30.123456Z");
    // The top bit of the first half: UUID.compareTo sees "80…" as negative, so below "7f…".
    private static final UUID TOP_BIT_CLEAR =
            UUID.fromString("7fffffff-ffff-7fff-bfff-ffffffffffff");
    private static final UUID TOP_BIT_SET = UUID.fromString("80000000-0000-7000-8000-000000000000");

    @Test
    void newestFirstOrdersByInstantThenByTheHigherId() {
        ActivityPosition older = new ActivityPosition(AT.minusSeconds(1), TOP_BIT_SET);
        ActivityPosition lowerId = new ActivityPosition(AT, TOP_BIT_CLEAR);
        ActivityPosition higherId = new ActivityPosition(AT, TOP_BIT_SET);
        List<ActivityPosition> positions = new ArrayList<>(List.of(older, lowerId, higherId));

        positions.sort(ActivityPosition.NEWEST_FIRST);

        assertThat(positions).containsExactly(higherId, lowerId, older);
    }

    @Test
    void ordersIdsAsUnsignedBytesLikePostgres() {
        assertThat(TOP_BIT_SET.compareTo(TOP_BIT_CLEAR)).isNegative();
        assertThat(ActivityPosition.UUID_ORDER.compare(TOP_BIT_SET, TOP_BIT_CLEAR)).isPositive();
    }
}
