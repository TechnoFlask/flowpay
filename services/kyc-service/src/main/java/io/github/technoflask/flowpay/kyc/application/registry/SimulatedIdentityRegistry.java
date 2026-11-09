package io.github.technoflask.flowpay.kyc.application.registry;

import io.github.technoflask.flowpay.kyc.application.domain.IdentityDetails;
import io.github.technoflask.flowpay.kyc.application.domain.RejectionReason;
import io.github.technoflask.flowpay.kyc.application.registry.RegistryAnswer.Confirmed;
import io.github.technoflask.flowpay.kyc.application.registry.RegistryAnswer.Denied;
import java.time.Duration;
import java.util.Objects;
import java.util.random.RandomGenerator;

/**
 * A stand-in for the Identity Registry. Outcomes are deterministic rules on the PAN, checked in
 * this order (the PAN's 4 digits are characters 6 to 9):
 *
 * <ol>
 *   <li>digits {@code 9999}: always unavailable, a deterministic outage;
 *   <li>digits {@code 0000}: denied, {@code PAN_INOPERATIVE};
 *   <li>last letter {@code Z}: denied, {@code IDENTITY_MISMATCH};
 *   <li>anything else: confirmed.
 * </ol>
 *
 * <p>Latency and random failures come from {@link IdentityRegistryProperties}.
 */
public final class SimulatedIdentityRegistry implements IdentityRegistry {

    /** Waits for the simulated latency; tests record it instead. */
    @FunctionalInterface
    public interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

    private final IdentityRegistryProperties properties;
    private final RandomGenerator random;
    private final Sleeper sleeper;

    public SimulatedIdentityRegistry(IdentityRegistryProperties properties) {
        this(properties, RandomGenerator.getDefault(), Thread::sleep);
    }

    SimulatedIdentityRegistry(
            IdentityRegistryProperties properties, RandomGenerator random, Sleeper sleeper) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.random = Objects.requireNonNull(random, "random");
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
    }

    @Override
    public RegistryAnswer check(IdentityDetails details) {
        simulateLatency();
        String pan = details.pan().value();
        String digits = pan.substring(5, 9);
        if (digits.equals("9999") || random.nextDouble() < properties.failureRate()) {
            throw new IdentityRegistryUnavailableException("Identity Registry unavailable");
        }
        if (digits.equals("0000")) {
            return new Denied(RejectionReason.PAN_INOPERATIVE);
        }
        if (pan.charAt(9) == 'Z') {
            return new Denied(RejectionReason.IDENTITY_MISMATCH);
        }
        return new Confirmed();
    }

    private void simulateLatency() {
        long min = properties.minLatency().toMillis();
        long spread = properties.maxLatency().toMillis() - min;
        Duration latency = Duration.ofMillis(min + random.nextLong(spread + 1));
        try {
            sleeper.sleep(latency);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IdentityRegistryUnavailableException(
                    "Interrupted waiting for the registry", e);
        }
    }

    @Override
    public String toString() {
        return "SimulatedIdentityRegistry[" + properties + "]";
    }
}
