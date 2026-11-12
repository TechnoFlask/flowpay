package io.github.technoflask.flowpay.wallet;

import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;

/** Starting concurrent test threads together. */
public final class TestBarriers {

    private TestBarriers() {}

    /**
     * Waits until every party reaches the barrier, so they all go at once.
     *
     * @throws IllegalStateException if they don't within 10 seconds, or the wait is interrupted
     */
    public static void awaitAll(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
