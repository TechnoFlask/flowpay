package io.github.technoflask.flowpay.platform.testing;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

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

    /**
     * Runs every task on its own thread, all released together, and waits up to 60 seconds for them
     * all. Keep the count under the connection pool (10) when each task holds a connection while it
     * waits on a lock.
     *
     * @return the results, in the tasks' order
     */
    public static <T> List<T> runAtOnce(List<Supplier<T>> tasks) throws Exception {
        CyclicBarrier start = new CyclicBarrier(tasks.size());
        // One thread each: the barrier needs every party running at once.
        ExecutorService threads = Executors.newFixedThreadPool(tasks.size());
        List<CompletableFuture<T>> futures = new ArrayList<>();
        for (Supplier<T> task : tasks) {
            futures.add(
                    CompletableFuture.supplyAsync(
                            () -> {
                                awaitAll(start);
                                return task.get();
                            },
                            threads));
        }
        try {
            CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                    .get(60, TimeUnit.SECONDS);
        } finally {
            threads.shutdownNow();
        }
        List<T> results = new ArrayList<>();
        for (CompletableFuture<T> future : futures) {
            results.add(future.get());
        }
        return results;
    }
}
