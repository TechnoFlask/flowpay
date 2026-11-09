package io.github.technoflask.flowpay.platform.ids;

import java.security.SecureRandom;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.random.RandomGenerator;

/**
 * RFC 9562 version 7 UUIDs: 48 bits of Unix milliseconds, then randomness. Ids made later sort
 * later, so B-tree inserts land at the end of the index; the random bits keep them unguessable. The
 * JDK has no v7 generator.
 *
 * <p>Monotonic within this process (RFC 9562 §6.2, method 1): the 12 {@code rand_a} bits are a
 * counter, seeded randomly each millisecond and incremented for each id in it. If the clock goes
 * back, the last timestamp is kept and the counter goes on; when the counter overflows, the
 * timestamp moves one millisecond ahead. So order always holds. The 62 {@code rand_b} bits are
 * always fresh randomness.
 */
public final class UuidV7 {

    private static final UuidV7 DEFAULT = new UuidV7(System::currentTimeMillis, new SecureRandom());

    private static final long VERSION = 0x7000L;
    private static final long VARIANT = 0x8000_0000_0000_0000L;
    private static final long RAND_B = 0x3FFF_FFFF_FFFF_FFFFL;
    private static final int COUNTER_MAX = 0xFFF;

    /** Seeds leave at least 2048 increments before an overflow. */
    private static final int SEED_MAX = 0x7FF;

    private final LongSupplier millis;
    private final RandomGenerator random;

    private long lastMillis = Long.MIN_VALUE;
    private int counter;

    UuidV7(LongSupplier millis, RandomGenerator random) {
        this.millis = millis;
        this.random = random;
    }

    public static UUID generate() {
        return DEFAULT.next();
    }

    synchronized UUID next() {
        long now = millis.getAsLong();
        if (now > lastMillis) {
            lastMillis = now;
            counter = random.nextInt(SEED_MAX + 1);
        } else if (counter < COUNTER_MAX) {
            counter++;
        } else {
            lastMillis++;
            counter = random.nextInt(SEED_MAX + 1);
        }
        long msb = (lastMillis << 16) | VERSION | counter;
        long lsb = VARIANT | (random.nextLong() & RAND_B);
        return new UUID(msb, lsb);
    }
}
