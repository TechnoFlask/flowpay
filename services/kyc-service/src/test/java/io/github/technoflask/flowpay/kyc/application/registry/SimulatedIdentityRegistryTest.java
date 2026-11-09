package io.github.technoflask.flowpay.kyc.application.registry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.technoflask.flowpay.kyc.application.domain.DateOfBirth;
import io.github.technoflask.flowpay.kyc.application.domain.IdentityDetails;
import io.github.technoflask.flowpay.kyc.application.domain.LegalName;
import io.github.technoflask.flowpay.kyc.application.domain.Pan;
import io.github.technoflask.flowpay.kyc.application.domain.RejectionReason;
import io.github.technoflask.flowpay.kyc.application.registry.RegistryAnswer.Confirmed;
import io.github.technoflask.flowpay.kyc.application.registry.RegistryAnswer.Denied;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.Test;

class SimulatedIdentityRegistryTest {

    private static final IdentityRegistryProperties NO_FAILURES =
            new IdentityRegistryProperties(Duration.ZERO, Duration.ZERO, 0.0);

    private final List<Duration> slept = new ArrayList<>();

    @Test
    void anOrdinaryPanIsConfirmed() {
        assertThat(registry(NO_FAILURES).check(details("ABCPE1234F"))).isEqualTo(new Confirmed());
    }

    @Test
    void digitsZeroZeroZeroZeroMeanAnInoperativePan() {
        assertThat(registry(NO_FAILURES).check(details("ABCPE0000F")))
                .isEqualTo(new Denied(RejectionReason.PAN_INOPERATIVE));
    }

    @Test
    void aPanEndingInZIsAMismatch() {
        assertThat(registry(NO_FAILURES).check(details("ABCPE1234Z")))
                .isEqualTo(new Denied(RejectionReason.IDENTITY_MISMATCH));
    }

    @Test
    void inoperativeWinsOverMismatch() {
        assertThat(registry(NO_FAILURES).check(details("ABCPE0000Z")))
                .isEqualTo(new Denied(RejectionReason.PAN_INOPERATIVE));
    }

    /** A deterministic outage, for the DLT acceptance test and the #13 demo. */
    @Test
    void digitsNineNineNineNineAlwaysFail() {
        SimulatedIdentityRegistry registry = registry(NO_FAILURES);

        assertThatThrownBy(() -> registry.check(details("ABCPE9999F")))
                .isInstanceOf(IdentityRegistryUnavailableException.class);
    }

    @Test
    void aFailureRateOfOneFailsEveryCall() {
        SimulatedIdentityRegistry registry =
                registry(new IdentityRegistryProperties(Duration.ZERO, Duration.ZERO, 1.0));

        assertThatThrownBy(() -> registry.check(details("ABCPE1234F")))
                .isInstanceOf(IdentityRegistryUnavailableException.class);
    }

    /** The registry never sees the PAN in an exception message. */
    @Test
    void aFailureDoesNotNameThePan() {
        SimulatedIdentityRegistry registry = registry(NO_FAILURES);

        assertThatThrownBy(() -> registry.check(details("ABCPE9999F")))
                .message()
                .doesNotContain("ABCPE")
                .doesNotContain("9999");
    }

    @Test
    void latencyStaysWithinTheConfiguredRange() {
        Duration min = Duration.ofMillis(50);
        Duration max = Duration.ofMillis(300);
        SimulatedIdentityRegistry registry =
                registry(new IdentityRegistryProperties(min, max, 0.0));

        for (int i = 0; i < 50; i++) {
            registry.check(details("ABCPE1234F"));
        }

        assertThat(slept).hasSize(50).allSatisfy(d -> assertThat(d).isBetween(min, max));
    }

    /** DUPLICATE_PAN is found by us when verifying, never by the registry. */
    @Test
    void theRegistryCannotAnswerDuplicatePan() {
        assertThatThrownBy(() -> new Denied(RejectionReason.DUPLICATE_PAN))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void propertiesRejectABadRange() {
        assertThatThrownBy(
                        () ->
                                new IdentityRegistryProperties(
                                        Duration.ofMillis(300), Duration.ofMillis(50), 0.0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () ->
                                new IdentityRegistryProperties(
                                        Duration.ofMillis(-1), Duration.ofMillis(50), 0.0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void propertiesRejectAFailureRateOutsideZeroToOne() {
        assertThatThrownBy(() -> new IdentityRegistryProperties(Duration.ZERO, Duration.ZERO, -0.1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new IdentityRegistryProperties(Duration.ZERO, Duration.ZERO, 1.1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private SimulatedIdentityRegistry registry(IdentityRegistryProperties properties) {
        return new SimulatedIdentityRegistry(
                properties, RandomGenerator.of("L64X128MixRandom"), slept::add);
    }

    private static IdentityDetails details(String pan) {
        LocalDate today = LocalDate.parse("2026-11-09");
        return new IdentityDetails(
                LegalName.parse("Asha Rao"),
                DateOfBirth.of(LocalDate.parse("1990-05-17"), today),
                Pan.parse(pan));
    }
}
