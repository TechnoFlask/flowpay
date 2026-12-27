package io.github.technoflask.flowpay.kyc.application.registry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.timelimiter.TimeLimiter;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;
import io.github.technoflask.flowpay.kyc.application.domain.DateOfBirth;
import io.github.technoflask.flowpay.kyc.application.domain.IdentityDetails;
import io.github.technoflask.flowpay.kyc.application.domain.LegalName;
import io.github.technoflask.flowpay.kyc.application.domain.Pan;
import io.github.technoflask.flowpay.kyc.application.domain.RejectionReason;
import io.github.technoflask.flowpay.kyc.application.registry.RegistryAnswer.Confirmed;
import io.github.technoflask.flowpay.kyc.application.registry.RegistryAnswer.Denied;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ResilientIdentityRegistryTest {

    private static final IdentityDetails DETAILS =
            new IdentityDetails(
                    LegalName.parse("Asha Rao"),
                    DateOfBirth.of(LocalDate.parse("1990-05-17"), LocalDate.parse("2026-11-09")),
                    Pan.parse("ABCPE1234F"));

    private final AtomicInteger calls = new AtomicInteger();
    private ResilientIdentityRegistry registry;

    @AfterEach
    void close() {
        if (registry != null) {
            registry.close();
        }
    }

    @Test
    void passesAnAnswerThrough() {
        registry = resilient(answers(Confirmed::new));

        assertThat(registry.check(DETAILS)).isEqualTo(new Confirmed());
        assertThat(calls).hasValue(1);
    }

    /** A denial is an answer: asking again gives the same one, so it is never retried. */
    @Test
    void doesNotRetryADenial() {
        registry = resilient(answers(() -> new Denied(RejectionReason.IDENTITY_MISMATCH)));

        assertThat(registry.check(DETAILS))
                .isEqualTo(new Denied(RejectionReason.IDENTITY_MISMATCH));
        assertThat(calls).hasValue(1);
    }

    @Test
    void retriesABlipThenAnswers() {
        registry = resilient(answers(this::down, this::down, Confirmed::new));

        assertThat(registry.check(DETAILS)).isEqualTo(new Confirmed());
        assertThat(calls).hasValue(3);
    }

    /** After its attempts it gives up, so the Kafka error handler takes over (retry, then DLT). */
    @Test
    void givesUpAfterTheConfiguredAttempts() {
        registry = resilient(answers(this::down, this::down, this::down, Confirmed::new));

        assertThatThrownBy(() -> registry.check(DETAILS))
                .isInstanceOf(IdentityRegistryUnavailableException.class);
        assertThat(calls).hasValue(3);
    }

    @Test
    void aSlowCallTimesOutAndIsRetried() {
        registry = resilient(answers(this::slow, Confirmed::new));

        assertThat(registry.check(DETAILS)).isEqualTo(new Confirmed());
        assertThat(calls).hasValue(2);
    }

    @Test
    void aTimeoutOnEveryAttemptIsUnavailable() {
        // No call may answer in time here, so the timeout can be short.
        registry = resilient(answers(this::slow, this::slow, this::slow), Duration.ofMillis(100));

        assertThatThrownBy(() -> registry.check(DETAILS))
                .isInstanceOf(IdentityRegistryUnavailableException.class)
                .hasMessageContaining("timed out");
        assertThat(calls).hasValue(3);
    }

    /** Anything but a transient failure is not the retry's business: it propagates unchanged. */
    @Test
    void doesNotRetryOtherFailures() {
        registry =
                resilient(
                        answers(
                                () -> {
                                    throw new IllegalStateException("unrecognised answer");
                                }));

        assertThatThrownBy(() -> registry.check(DETAILS))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("unrecognised answer");
        assertThat(calls).hasValue(1);
    }

    private RegistryAnswer down() {
        throw new IdentityRegistryUnavailableException("down");
    }

    private RegistryAnswer slow() {
        try {
            Thread.sleep(Duration.ofSeconds(30));
        } catch (InterruptedException e) {
            // Cancelled by the timeout, as it should be.
            Thread.currentThread().interrupt();
        }
        return new Confirmed();
    }

    /** One call's outcome: an answer, or a throw. Not generic, so varargs stay warning-free. */
    @FunctionalInterface
    private interface Result {
        RegistryAnswer get();
    }

    /** A registry that gives these results in turn (the last one repeats), counting calls. */
    private IdentityRegistry answers(Result... results) {
        Deque<Result> queue = new ArrayDeque<>(List.of(results));
        return details -> {
            calls.incrementAndGet();
            Result next = queue.size() > 1 ? queue.poll() : queue.peek();
            return next.get();
        };
    }

    /**
     * application.yml's settings, with a fast retry; {@code KycServiceApplicationTest} checks
     * those. The timeout leaves a call that answers at once room on a slow machine.
     */
    private static ResilientIdentityRegistry resilient(IdentityRegistry delegate) {
        return resilient(delegate, Duration.ofSeconds(2));
    }

    private static ResilientIdentityRegistry resilient(
            IdentityRegistry delegate, Duration timeout) {
        return new ResilientIdentityRegistry(
                delegate,
                Retry.of(
                        ResilientIdentityRegistry.NAME,
                        RetryConfig.custom()
                                .maxAttempts(3)
                                .intervalFunction(
                                        IntervalFunction.ofExponentialBackoff(
                                                Duration.ofMillis(1), 2.0))
                                .retryExceptions(IdentityRegistryUnavailableException.class)
                                .build()),
                TimeLimiter.of(
                        ResilientIdentityRegistry.NAME,
                        TimeLimiterConfig.custom()
                                .timeoutDuration(timeout)
                                .cancelRunningFuture(true)
                                .build()));
    }
}
