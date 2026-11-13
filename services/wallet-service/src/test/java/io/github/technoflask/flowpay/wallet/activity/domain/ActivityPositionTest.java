package io.github.technoflask.flowpay.wallet.activity.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ActivityPositionTest {

    private static final Instant AT = Instant.parse("2026-11-13T10:15:30.123456Z");
    private static final UUID ID = UUID.fromString("019a7c1e-0000-7000-8000-000000000001");

    @Test
    void aCursorReadsBackAsTheSamePosition() {
        ActivityPosition position = new ActivityPosition(AT, ID);

        assertThat(ActivityPosition.fromCursor(position.toCursor())).contains(position);
    }

    @Test
    void aCursorIsUrlSafe() {
        assertThat(new ActivityPosition(AT, ID).toCursor()).matches("[A-Za-z0-9_-]+");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "not base64 !",
                "2026-11-13T10:15:30.123456Z|019a7c1e-0000-7000-8000-000000000001",
            })
    void rejectsWhatIsNotAToken(String cursor) {
        assertThat(ActivityPosition.fromCursor(cursor)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "2026-11-13T10:15:30.123456Z",
                "2026-11-13T10:15:30.123456Z|not-a-uuid",
                "yesterday|019a7c1e-0000-7000-8000-000000000001",
                // Not the form toCursor writes: one position, one token.
                "2026-11-13T10:15:30.123456Z|1-0-7000-8000-1",
                "2026-11-13T10:15:30.123456Z|019A7C1E-0000-7000-8000-000000000001",
                "2026-11-13T10:15:30.1234560Z|019a7c1e-0000-7000-8000-000000000001",
                // Postgres keeps microseconds; a nanosecond position can't be one it stored.
                "2026-11-13T10:15:30.123456789Z|019a7c1e-0000-7000-8000-000000000001",
            })
    void rejectsATokenOfAnythingButAPosition(String decoded) {
        String cursor =
                Base64.getUrlEncoder()
                        .withoutPadding()
                        .encodeToString(decoded.getBytes(StandardCharsets.UTF_8));

        assertThat(ActivityPosition.fromCursor(cursor)).isEmpty();
    }

    @Test
    void newestFirstOrdersByInstantThenById() {
        UUID lower = UUID.fromString("019a7c1e-0000-7000-8000-000000000001");
        UUID higher = UUID.fromString("019a7c1e-0000-7000-8000-000000000002");
        ActivityPosition older = new ActivityPosition(AT.minusSeconds(1), higher);
        ActivityPosition sameInstantLowerId = new ActivityPosition(AT, lower);
        ActivityPosition sameInstantHigherId = new ActivityPosition(AT, higher);
        List<ActivityPosition> positions =
                new ArrayList<>(List.of(older, sameInstantLowerId, sameInstantHigherId));

        positions.sort(ActivityPosition.NEWEST_FIRST);

        assertThat(positions).containsExactly(sameInstantHigherId, sameInstantLowerId, older);
    }

    @Test
    void ordersIdsAsUnsignedBytesLikePostgres() {
        UUID topBitClear = UUID.fromString("7fffffff-ffff-7fff-bfff-ffffffffffff");
        UUID topBitSet = UUID.fromString("80000000-0000-7000-8000-000000000000");

        // UUID.compareTo says the opposite: it compares signed halves.
        assertThat(topBitSet.compareTo(topBitClear)).isNegative();
        assertThat(ActivityPosition.UUID_ORDER.compare(topBitSet, topBitClear)).isPositive();
    }
}
