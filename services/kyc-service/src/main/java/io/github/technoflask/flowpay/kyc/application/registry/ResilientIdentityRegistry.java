package io.github.technoflask.flowpay.kyc.application.registry;

import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.timelimiter.TimeLimiter;
import io.github.technoflask.flowpay.kyc.application.domain.IdentityDetails;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeoutException;
import lombok.extern.slf4j.Slf4j;

/**
 * Wraps an {@link IdentityRegistry} in a timeout per call and a short retry, both configured by the
 * Resilience4j starter under the instance name {@link #NAME}. Only {@link
 * IdentityRegistryUnavailableException} (a timeout counts as one) is retried: an answer, a denial
 * included, is final, and any other failure propagates unchanged. When the attempts run out the
 * last {@code IdentityRegistryUnavailableException} propagates, and the application is asked about
 * again later.
 *
 * <p>Each call runs on a virtual thread so the timeout can abandon it; it is cancelled with an
 * interrupt. A real HTTP adapter would rely on its client's timeouts instead.
 */
@Slf4j
public final class ResilientIdentityRegistry implements IdentityRegistry, AutoCloseable {

    /** The Resilience4j instance name, under {@code resilience4j.retry/timelimiter.instances}. */
    public static final String NAME = "identity-registry";

    private final IdentityRegistry delegate;
    private final Retry retry;
    private final TimeLimiter timeLimiter;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    /** Hand-written: it subscribes the retry log. */
    public ResilientIdentityRegistry(
            IdentityRegistry delegate, Retry retry, TimeLimiter timeLimiter) {
        this.delegate = delegate;
        this.retry = retry;
        this.timeLimiter = timeLimiter;
        // The message only: identity details never reach an exception message.
        retry.getEventPublisher()
                .onRetry(
                        event ->
                                log.warn(
                                        "Identity Registry attempt {} failed, retrying in {}: {}",
                                        event.getNumberOfRetryAttempts(),
                                        event.getWaitInterval(),
                                        event.getLastThrowable().getMessage()));
    }

    @Override
    public RegistryAnswer check(IdentityDetails details) {
        return retry.executeSupplier(() -> checkWithTimeout(details));
    }

    private RegistryAnswer checkWithTimeout(IdentityDetails details) {
        try {
            return timeLimiter.executeFutureSupplier(
                    () -> executor.submit(() -> delegate.check(details)));
        } catch (TimeoutException e) {
            throw new IdentityRegistryUnavailableException(
                    "Identity Registry timed out after "
                            + timeLimiter.getTimeLimiterConfig().getTimeoutDuration(),
                    e);
        } catch (ExecutionException e) {
            // A failed future always has a cause; the exception itself is only a fallback.
            throw unwrap(Objects.requireNonNullElse(e.getCause(), e));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IdentityRegistryUnavailableException("Identity Registry call interrupted", e);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IdentityRegistryUnavailableException("Identity Registry call failed", e);
        }
    }

    private static RuntimeException unwrap(Throwable cause) {
        if (cause instanceof RuntimeException runtime) {
            return runtime;
        }
        if (cause instanceof Error error) {
            throw error;
        }
        return new IdentityRegistryUnavailableException("Identity Registry call failed", cause);
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }

    @Override
    public String toString() {
        return "ResilientIdentityRegistry[" + delegate + "]";
    }
}
