package io.github.technoflask.flowpay.wallet.activity.api.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ActivityCursorTest {

    private static final ActivityPosition POSITION =
            new ActivityPosition(
                    Instant.parse("2026-11-13T10:15:30.123456Z"),
                    UUID.fromString("019a7c1e-0000-7000-8000-000000000001"));

    @Test
    void aCursorReadsBackAsTheSamePosition() {
        assertThat(ActivityCursor.decode(ActivityCursor.encode(POSITION))).contains(POSITION);
    }

    @Test
    void aCursorIsUrlSafe() {
        assertThat(ActivityCursor.encode(POSITION)).matches("[A-Za-z0-9_-]+");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "not base64 !",
                "2026-11-13T10:15:30.123456Z|019a7c1e-0000-7000-8000-000000000001",
            })
    void rejectsWhatIsNotAToken(String cursor) {
        assertThat(ActivityCursor.decode(cursor)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "2026-11-13T10:15:30.123456Z",
                "2026-11-13T10:15:30.123456Z|not-a-uuid",
                "yesterday|019a7c1e-0000-7000-8000-000000000001",
                // Other spellings of a position toCursor never writes: one position, one token.
                "2026-11-13T10:15:30.123456Z|1-0-7000-8000-1",
                "2026-11-13T10:15:30.123456Z|019A7C1E-0000-7000-8000-000000000001",
                "2026-11-13T10:15:30.1234560Z|019a7c1e-0000-7000-8000-000000000001",
                // Postgres keeps microseconds; a nanosecond position can't be one it stored.
                "2026-11-13T10:15:30.123456789Z|019a7c1e-0000-7000-8000-000000000001",
                // Instants timestamptz can't hold, or no movement has: refused, not sent to
                // Postgres.
                "+999999-12-31T23:59:59Z|019a7c1e-0000-7000-8000-000000000001",
                "-999999-01-01T00:00:00Z|019a7c1e-0000-7000-8000-000000000001",
                "1969-12-31T23:59:59Z|019a7c1e-0000-7000-8000-000000000001",
            })
    void rejectsATokenOfAnythingButAStorablePosition(String plain) {
        assertThat(ActivityCursor.decode(base64(plain, false))).isEmpty();
    }

    /** Base64 decoders forgive padding and stray trailing bits; the cursor does not. */
    @Test
    void rejectsAnotherSpellingOfAValidToken() {
        String token = ActivityCursor.encode(POSITION);
        String padded = base64(POSITION.occurredAt() + "|" + POSITION.id(), true);

        assertThat(padded).isNotEqualTo(token);
        assertThat(ActivityCursor.decode(padded)).isEmpty();
    }

    @Test
    void noCursorIsTheFirstPage() {
        assertThat(ActivityCursor.positionOf(null)).isNull();
    }

    @Test
    void anUnvalidatedBadCursorIsAProgrammingError() {
        assertThatIllegalArgumentException().isThrownBy(() -> ActivityCursor.positionOf("x"));
    }

    private static String base64(String plain, boolean padded) {
        Base64.Encoder encoder = Base64.getUrlEncoder();
        return (padded ? encoder : encoder.withoutPadding())
                .encodeToString(plain.getBytes(StandardCharsets.UTF_8));
    }
}
