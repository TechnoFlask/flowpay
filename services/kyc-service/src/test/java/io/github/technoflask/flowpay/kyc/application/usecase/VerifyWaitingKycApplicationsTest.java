package io.github.technoflask.flowpay.kyc.application.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.technoflask.flowpay.kyc.application.domain.IdentityDetails;
import io.github.technoflask.flowpay.kyc.application.domain.KycStatus;
import io.github.technoflask.flowpay.kyc.application.persistence.KycApplicationRepository;
import io.github.technoflask.flowpay.kyc.application.registry.IdentityRegistry;
import io.github.technoflask.flowpay.kyc.application.registry.IdentityRegistryUnavailableException;
import io.github.technoflask.flowpay.kyc.application.registry.RegistryAnswer.Confirmed;
import io.github.technoflask.flowpay.platform.Alerts;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * The job against the real schema, run by hand, with the registry stubbed and the clock moved by
 * the test. The clock starts in 2020, so the job sees only this class's applications: every other
 * test's were submitted later. Each test ends with none waiting.
 */
@SpringBootTest
class VerifyWaitingKycApplicationsTest {

    private static final Instant START = Instant.parse("2020-01-01T10:00:00Z");
    private static final Duration LONG_ENOUGH = Duration.ofMinutes(5);
    private static final AtomicReference<Instant> now = new AtomicReference<>(START);

    @TestConfiguration
    static class MovableClock {
        @Bean
        @Primary
        Clock movableClock() {
            InstantSource source = now::get;
            return source.withZone(ZoneOffset.UTC);
        }
    }

    @Autowired private VerifyWaitingKycApplications job;
    @Autowired private SubmitKycApplication submit;
    @Autowired private KycApplicationRepository applications;
    @MockitoBean private IdentityRegistry registry;

    private final Logger log = (Logger) LoggerFactory.getLogger(VerifyWaitingKycApplications.class);
    private final ListAppender<ILoggingEvent> logged = new ListAppender<>();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "kyc");
    }

    @BeforeEach
    void start() {
        now.set(START);
        logged.start();
        log.addAppender(logged);
    }

    @AfterEach
    void decideWhateverStillWaits() {
        log.detachAppender(logged);
        reset(registry);
        registryIsUp();
        advance(LONG_ENOUGH);
        job.verifyAll();
    }

    @Test
    void afterAnOutageEveryWaitingApplicationIsDecided() {
        UUID ravi = submitted(randomPan());
        UUID priya = submitted(randomPan());
        registryIsDown();
        advance(LONG_ENOUGH);
        job.verifyAll();
        assertThat(List.of(status(ravi), status(priya))).containsOnly(KycStatus.SUBMITTED);

        reset(registry);
        registryIsUp();
        advance(LONG_ENOUGH);
        job.verifyAll();

        assertThat(List.of(status(ravi), status(priya))).containsOnly(KycStatus.VERIFIED);
    }

    /** Ravi's application is older, so it is asked about first. */
    @Test
    void oneThatAlwaysFailsHoldsUpNobodyElse() {
        String ravisPan = randomPan();
        UUID ravi = submitted(ravisPan);
        advance(Duration.ofSeconds(1));
        UUID priya = submitted(randomPan());
        registryFailsOnlyFor(ravisPan, new IdentityRegistryUnavailableException("down"));
        advance(LONG_ENOUGH);

        job.verifyAll();

        assertThat(status(ravi)).isEqualTo(KycStatus.SUBMITTED);
        assertThat(status(priya)).isEqualTo(KycStatus.VERIFIED);
    }

    /** A bug, or anything else that isn't an outage, is contained the same way. */
    @Test
    void anUnexpectedFailureHoldsUpNobodyElse() {
        String ravisPan = randomPan();
        UUID ravi = submitted(ravisPan);
        advance(Duration.ofSeconds(1));
        UUID priya = submitted(randomPan());
        registryFailsOnlyFor(ravisPan, new IllegalStateException("a bug"));
        advance(LONG_ENOUGH);

        job.verifyAll();

        assertThat(status(ravi)).isEqualTo(KycStatus.SUBMITTED);
        assertThat(status(priya)).isEqualTo(KycStatus.VERIFIED);
    }

    @Test
    void aFreshApplicationIsLeftToItsEvent() {
        registryIsUp();
        UUID fresh = submitted(randomPan());
        advance(LONG_ENOUGH.minusSeconds(1));

        job.verifyAll();

        verify(registry, never()).check(any());
        assertThat(status(fresh)).isEqualTo(KycStatus.SUBMITTED);
    }

    @Test
    void aDecidedApplicationIsNotAskedAboutAgain() {
        registryIsUp();
        submitted(randomPan());
        advance(LONG_ENOUGH);
        job.verifyAll();
        clearInvocations(registry);

        advance(LONG_ENOUGH);
        job.verifyAll();

        verify(registry, never()).check(any());
    }

    @Test
    void alertsOnceADayHoweverManyWait() {
        UUID oldest = submitted(randomPan());
        advance(Duration.ofSeconds(1));
        submitted(randomPan());
        registryIsDown();

        now.set(START.plus(Duration.ofHours(24)).minusSeconds(1));
        job.verifyAll();
        assertThat(alerts()).isEmpty();

        advance(Duration.ofMinutes(5));
        job.verifyAll();
        advance(Duration.ofMinutes(5));
        job.verifyAll();
        assertThat(alerts())
                .singleElement()
                .satisfies(alert -> assertThat(alert).startsWith("2 KYC").contains("" + oldest));

        advance(Duration.ofHours(24));
        job.verifyAll();
        assertThat(alerts()).hasSize(2);
    }

    /** Someone waiting too long again, after all was well, must not fall under the old reminder. */
    @Test
    void aNewProblemAlertsAtOnceEvenWithinADayOfTheLastAlert() {
        submitted(randomPan());
        registryIsDown();
        advance(Duration.ofHours(24));
        // Submitted later, so not overdue when the first alert comes.
        UUID second = submitted(randomPan());
        job.verifyAll();
        assertThat(alerts()).hasSize(1);

        // The first is decided; the second is too fresh to be asked about.
        reset(registry);
        registryIsUp();
        advance(Duration.ofMinutes(1));
        job.verifyAll();
        assertThat(status(second)).isEqualTo(KycStatus.SUBMITTED);

        reset(registry);
        registryIsDown();
        now.set(START.plus(Duration.ofHours(48)));
        job.verifyAll();

        assertThat(alerts()).hasSize(2);
        assertThat(alerts().getLast()).startsWith("1 KYC").contains(second.toString());
    }

    private void registryIsUp() {
        when(registry.check(any())).thenReturn(new Confirmed());
    }

    private void registryIsDown() {
        when(registry.check(any())).thenThrow(new IdentityRegistryUnavailableException("down"));
    }

    private void registryFailsOnlyFor(String pan, RuntimeException failure) {
        when(registry.check(any()))
                .thenAnswer(
                        call -> {
                            IdentityDetails details = call.getArgument(0);
                            if (details.pan().value().equals(pan)) {
                                throw failure;
                            }
                            return new Confirmed();
                        });
    }

    private static void advance(Duration duration) {
        now.updateAndGet(instant -> instant.plus(duration));
    }

    private KycStatus status(UUID application) {
        return applications.find(application).orElseThrow().status();
    }

    private List<String> alerts() {
        return logged.list.stream()
                .filter(e -> e.getMarkerList() != null && e.getMarkerList().contains(Alerts.ALERT))
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    /** Each application is its own Customer's: one open application per Customer. */
    private UUID submitted(String pan) {
        SubmitKycApplication.Result result =
                submit.handle(
                        new SubmitKycApplication.Command(
                                UUID.randomUUID(), "Ananya Verma", "1990-04-12", pan));
        assertThat(result).isInstanceOf(SubmitKycApplication.Submitted.class);
        return ((SubmitKycApplication.Submitted) result).application().id();
    }

    /** Verified rows outlive a test, so each application gets its own PAN. */
    private static String randomPan() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        return "%c%c%cP%c%04d%c"
                .formatted(
                        letter(random),
                        letter(random),
                        letter(random),
                        letter(random),
                        1 + random.nextInt(9998),
                        letter(random));
    }

    private static char letter(ThreadLocalRandom random) {
        return (char) ('A' + random.nextInt(26));
    }
}
