package io.github.technoflask.flowpay.gateway.limits;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.TimeMeter;
import io.github.technoflask.flowpay.gateway.limits.RequestsPerMinute.Limit;
import java.time.Duration;

/**
 * A token bucket per caller and limit. A bucket holds one minute's worth of requests and refills
 * evenly, so a burst is fine but can't be kept up.
 *
 * <p>Kept in memory: a restart fills every bucket, and a second gateway would count separately.
 *
 * <p>Bucket4j has a module that does this storing itself, {@code bucket4j_jdk17-caffeine}. One
 * gateway doesn't need it. To share the counts between several, use its Redis one, {@code
 * bucket4j_jdk17-lettuce}.
 */
class RequestCounts {

    private static final Duration FULL_AGAIN_AFTER = Duration.ofMinutes(1);

    private final RequestsPerMinute sizes;
    private final TimeMeter time;
    private final Cache<Caller, Bucket> buckets;

    RequestCounts(RequestsPerMinute sizes, TimeMeter time) {
        this.sizes = sizes;
        this.time = time;
        // An unused bucket is full after a minute, and a full one is the same as a new one, so
        // dropping it then gives nobody extra requests. No maximum size: that could drop one still
        // in use, and hand its caller a fresh limit.
        this.buckets =
                Caffeine.newBuilder()
                        .ticker(time::currentTimeNanos)
                        .expireAfterAccess(FULL_AGAIN_AFTER.multipliedBy(2))
                        .build();
    }

    /** Counts one request. Zero if it may go on, else how long until the next one may. */
    Duration count(Limit limit, String caller) {
        return Duration.ofNanos(
                bucket(limit, caller).tryConsumeAndReturnRemaining(1).getNanosToWaitForRefill());
    }

    /** What {@link #count} would answer, without counting. */
    Duration waitFor(Limit limit, String caller) {
        return Duration.ofNanos(
                bucket(limit, caller).estimateAbilityToConsume(1).getNanosToWaitForRefill());
    }

    private Bucket bucket(Limit limit, String caller) {
        return buckets.get(new Caller(limit, caller), _ -> newBucket(sizes.of(limit)));
    }

    private Bucket newBucket(int size) {
        return Bucket.builder()
                .addLimit(
                        bandwidth -> bandwidth.capacity(size).refillGreedy(size, FULL_AGAIN_AFTER))
                .withCustomTimePrecision(time)
                .build();
    }

    private record Caller(Limit limit, String id) {}
}
