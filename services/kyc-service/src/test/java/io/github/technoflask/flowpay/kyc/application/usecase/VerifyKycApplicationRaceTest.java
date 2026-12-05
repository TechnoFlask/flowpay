package io.github.technoflask.flowpay.kyc.application.usecase;

import static io.github.technoflask.flowpay.kyc.jooq.tables.Outbox.OUTBOX;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

import io.github.technoflask.flowpay.kyc.application.domain.KycApplication;
import io.github.technoflask.flowpay.kyc.application.domain.KycStatus;
import io.github.technoflask.flowpay.kyc.application.domain.RejectionReason;
import io.github.technoflask.flowpay.kyc.application.persistence.KycApplicationRepository;
import io.github.technoflask.flowpay.kyc.application.registry.IdentityRegistry;
import io.github.technoflask.flowpay.kyc.application.registry.RegistryAnswer.Confirmed;
import io.github.technoflask.flowpay.kyc.jooq.tables.records.OutboxRecord;
import io.github.technoflask.flowpay.platform.constraints.ConstraintViolation;
import io.github.technoflask.flowpay.platform.events.ConsumedEvent;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Two verifications of the same PAN that both pass the duplicate check: the unique index refuses
 * the second, and its retry rejects it as a duplicate. A barrier after the check holds both {@code
 * handle} transactions until each has checked, so the race happens every run.
 */
@SpringBootTest
@Import(FixedClock.class)
class VerifyKycApplicationRaceTest {

    @Autowired private VerifyKycApplication verify;
    @Autowired private SubmitKycApplication submit;
    @Autowired private TransactionTemplate transaction;
    @Autowired private DSLContext dsl;
    @MockitoSpyBean private KycApplicationRepository applications;
    @MockitoBean private IdentityRegistry registry;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "kyc");
    }

    @Test
    void theLoserOfTheRaceIsRejectedAsADuplicateOnItsRetry() throws Exception {
        when(registry.check(any())).thenReturn(new Confirmed());
        String samePan = randomPan();
        List<KycApplication> racers = List.of(submitted(samePan), submitted(samePan));
        List<ConsumedEvent<KycApplicationSubmitted>> events =
                racers.stream().map(VerifyKycApplicationRaceTest::event).toList();
        List<VerifyKycApplication.Prepared> prepared =
                events.stream().map(verify::prepare).toList();

        CyclicBarrier bothChecked = new CyclicBarrier(2);
        doAnswer(
                        check -> {
                            Object verifiedElsewhere = check.callRealMethod();
                            bothChecked.await(10, TimeUnit.SECONDS);
                            return verifiedElsewhere;
                        })
                .when(applications)
                .panAlreadyVerified(any());

        List<Optional<Throwable>> outcomes =
                runAtOnce(
                        List.of(
                                () -> handle(events.get(0), prepared.get(0)),
                                () -> handle(events.get(1), prepared.get(1))));

        // One committed; the other's decision hit the index and rolled back.
        int loserIndex = outcomes.get(0).isPresent() ? 0 : 1;
        KycApplication winner = racers.get(1 - loserIndex);
        KycApplication loser = racers.get(loserIndex);
        assertThat(outcomes.get(1 - loserIndex)).isEmpty();
        assertThat(outcomes.get(loserIndex))
                .get()
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(
                        e ->
                                assertThat(ConstraintViolation.of(e).orElseThrow().constraint())
                                        .isEqualTo("uq_kyc_application_verified_pan"));
        assertThat(statusOf(winner)).isEqualTo(KycStatus.VERIFIED);
        assertThat(statusOf(loser)).isEqualTo(KycStatus.SUBMITTED);
        assertThat(decisionEvents(loser)).isEmpty();

        // The retry, as the dispatcher would run it: both steps again, now without the barrier.
        reset(applications);
        ConsumedEvent<KycApplicationSubmitted> retry = events.get(loserIndex);
        assertThat(handle(retry, verify.prepare(retry))).isEmpty();

        KycApplication rejected = applications.find(loser.id()).orElseThrow();
        assertThat(rejected.status()).isEqualTo(KycStatus.REJECTED);
        assertThat(rejected.rejectionReason()).contains(RejectionReason.DUPLICATE_PAN);
        assertThat(decisionEvents(loser))
                .extracting(OutboxRecord::getType)
                .containsExactly("flowpay.kyc.KycRejected");
        assertThat(decisionEvents(winner))
                .extracting(OutboxRecord::getType)
                .containsExactly("flowpay.kyc.KycVerified");
    }

    /** One {@code handle} in its own transaction, as the inbox runs it; what it threw, if any. */
    private Optional<Throwable> handle(
            ConsumedEvent<KycApplicationSubmitted> event, VerifyKycApplication.Prepared prepared) {
        try {
            transaction.executeWithoutResult(_ -> verify.handle(event, prepared));
            return Optional.empty();
        } catch (RuntimeException e) {
            return Optional.of(e);
        }
    }

    /** Each task on its own thread, both started together; waits up to 60 seconds. */
    private static <T> List<T> runAtOnce(List<Supplier<T>> tasks) throws Exception {
        CyclicBarrier start = new CyclicBarrier(tasks.size());
        ExecutorService threads = Executors.newFixedThreadPool(tasks.size());
        try {
            List<CompletableFuture<T>> futures =
                    tasks.stream()
                            .map(
                                    task ->
                                            CompletableFuture.supplyAsync(
                                                    () -> {
                                                        await(start);
                                                        return task.get();
                                                    },
                                                    threads))
                            .toList();
            CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                    .get(60, TimeUnit.SECONDS);
            return futures.stream().map(CompletableFuture::join).toList();
        } finally {
            threads.shutdownNow();
        }
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private KycStatus statusOf(KycApplication application) {
        return applications.find(application.id()).orElseThrow().status();
    }

    /** Each racer is its own Customer: one open application per Customer. */
    private KycApplication submitted(String pan) {
        SubmitKycApplication.Result result =
                submit.handle(
                        new SubmitKycApplication.Command(
                                UUID.randomUUID(), "Ananya Verma", "1990-04-12", pan));
        assertThat(result).isInstanceOf(SubmitKycApplication.Submitted.class);
        return ((SubmitKycApplication.Submitted) result).application();
    }

    private static ConsumedEvent<KycApplicationSubmitted> event(KycApplication application) {
        return new ConsumedEvent<>(
                UUID.randomUUID(),
                KycApplicationSubmitted.TYPE,
                KycApplicationSubmitted.VERSION,
                application.id().toString(),
                null,
                new KycApplicationSubmitted(application.id(), application.customerId()));
    }

    private List<OutboxRecord> decisionEvents(KycApplication application) {
        return dsl.selectFrom(OUTBOX)
                .where(OUTBOX.AGGREGATE_ID.eq(application.id()))
                .and(OUTBOX.TYPE.in("flowpay.kyc.KycVerified", "flowpay.kyc.KycRejected"))
                .orderBy(OUTBOX.ID)
                .fetch();
    }

    /** Verified rows outlive a test, so each test gets its own PAN. */
    private static String randomPan() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        return "ABCP%c%04d%c"
                .formatted(
                        (char) ('A' + random.nextInt(26)),
                        1 + random.nextInt(9998),
                        (char) ('A' + random.nextInt(25)));
    }
}
