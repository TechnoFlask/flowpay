package io.github.technoflask.flowpay.platform.ids;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class UuidV7Test {

    private static final long T0 = 1_762_646_400_000L; // 2025-11-09T00:00:00Z

    private final AtomicLong clock = new AtomicLong(T0);
    private final UuidV7 ids = new UuidV7(clock::get, new SplittableRandom(42));

    @Test
    void isVersion7WithTheRfcVariant() {
        UUID id = UuidV7.generate();

        assertThat(id.version()).isEqualTo(7);
        assertThat(id.variant()).isEqualTo(2);
    }

    @Test
    void startsWithTheUnixMillis() {
        assertThat(timestampOf(ids.next())).isEqualTo(T0);
    }

    @Test
    void laterMillisSortAfter() {
        UUID first = ids.next();
        clock.incrementAndGet();
        UUID second = ids.next();

        assertThat(sortKey(second)).isGreaterThan(sortKey(first));
    }

    /** Thousands in one millisecond overflow the 12-bit counter; order must still hold. */
    @Test
    void isStrictlyIncreasingWithinOneMillisecond() {
        List<UUID> generated = generate(10_000);

        assertStrictlyIncreasing(generated);
        assertThat(generated).allSatisfy(id -> assertThat(id.version()).isEqualTo(7));
        assertThat(generated).allSatisfy(id -> assertThat(id.variant()).isEqualTo(2));
    }

    @Test
    void staysIncreasingWhenTheClockGoesBack() {
        UUID before = ids.next();
        clock.addAndGet(-5_000);
        UUID after = ids.next();

        assertThat(sortKey(after)).isGreaterThan(sortKey(before));
    }

    @Test
    void isUniqueAcrossThreads() {
        Set<UUID> seen = ConcurrentHashMap.newKeySet();

        IntStream.range(0, 20_000).parallel().forEach(i -> seen.add(UuidV7.generate()));

        assertThat(seen).hasSize(20_000);
    }

    private List<UUID> generate(int count) {
        List<UUID> generated = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            generated.add(ids.next());
        }
        return generated;
    }

    private static void assertStrictlyIncreasing(List<UUID> generated) {
        for (int i = 1; i < generated.size(); i++) {
            assertThat(sortKey(generated.get(i)))
                    .as("id %d sorts after id %d", i, i - 1)
                    .isGreaterThan(sortKey(generated.get(i - 1)));
        }
    }

    private static long timestampOf(UUID id) {
        return id.getMostSignificantBits() >>> 16;
    }

    /** Postgres orders uuids bytewise, which is the lowercase hex string's order. */
    private static String sortKey(UUID id) {
        return id.toString();
    }
}
