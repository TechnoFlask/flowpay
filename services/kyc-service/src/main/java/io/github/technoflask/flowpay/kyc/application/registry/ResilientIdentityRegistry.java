package io.github.technoflask.flowpay.kyc.application.registry;

import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.timelimiter.TimeLimiter;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;
import io.github.technoflask.flowpay.kyc.application.domain.IdentityDetails;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeoutException;
import lombok.extern.slf4j.Slf4j;

/**
 * Wraps an {@link IdentityRegistry} in a timeout per call and a short retry. Only {@link
 * IdentityRegistryUnavailableException} (a timeout counts as one) is retried: an answer, a denial
 * included, is final, and any other failure propagates unchanged. When the attempts run out the
 * last {@code IdentityRegistryUnavailableException} propagates, and the Kafka error handler takes
 * over.
 *
 * <p>Each call runs on a virtual thread so the timeout can abandon it; it is cancelled with an
 * interrupt. A real HTTP adapter would rely on its client's timeouts instead.
 */
@Slf4j
public final class ResilientIdentityRegistry implements IdentityRegistry, AutoCloseable {

    private final IdentityRegistry delegate;
    private final RegistryResilienceProperties properties;
    private final TimeLimiter timeLimiter;
    private final Retry retry;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public ResilientIdentityRegistry(
            IdentityRegistry delegate, RegistryResilienceProperties properties) {
        this.delegate = delegate;
        this.properties = properties;
        this.timeLimiter =
                TimeLimiter.of(
                        "identity-registry",
                        TimeLimiterConfig.custom()
                                .timeoutDuration(properties.timeout())
                                .cancelRunningFuture(true)
                                .build());
        this.retry =
                Retry.of(
                        "identity-registry",
                        RetryConfig.custom()
                                .maxAttempts(properties.maxAttempts())
                                .intervalFunction(
                                        IntervalFunction.ofExponentialBackoff(
                                                properties.initialBackoff(),
                                                properties.backoffMultiplier()))
                                .retryExceptions(IdentityRegistryUnavailableException.class)
                                .build());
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
                    "Identity Registry timed out after " + properties.timeout(), e);
        } catch (ExecutionException e) {
            // A failed future always has a cause; the exception itself is only a fallback.
            throw unwrap(Objects.requireNonNullElse(e.getCause(), e));
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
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
        return "ResilientIdentityRegistry[" + delegate + ", " + properties + "]";
    }
}
