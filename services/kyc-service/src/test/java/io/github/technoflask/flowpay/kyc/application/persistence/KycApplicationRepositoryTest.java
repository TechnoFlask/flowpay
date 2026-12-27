package io.github.technoflask.flowpay.kyc.application.persistence;

import static io.github.technoflask.flowpay.kyc.jooq.tables.KycApplication.KYC_APPLICATION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.technoflask.flowpay.kyc.application.crypto.PanHmac;
import io.github.technoflask.flowpay.kyc.application.domain.CooldownSchedule;
import io.github.technoflask.flowpay.kyc.application.domain.KycApplication;
import io.github.technoflask.flowpay.kyc.application.domain.KycHistory;
import io.github.technoflask.flowpay.kyc.application.domain.KycStatus;
import io.github.technoflask.flowpay.kyc.application.domain.Pan;
import io.github.technoflask.flowpay.kyc.application.domain.RejectionReason;
import io.github.technoflask.flowpay.kyc.application.domain.SubmissionCheck;
import io.github.technoflask.flowpay.kyc.application.domain.SubmissionRules;
import io.github.technoflask.flowpay.platform.constraints.ConstraintCategory;
import io.github.technoflask.flowpay.platform.constraints.ConstraintRegistry;
import io.github.technoflask.flowpay.platform.constraints.ConstraintViolation;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Against the real schema, as {@code kyc_app}, so the grants and constraints apply. */
@SpringBootTest
class KycApplicationRepositoryTest {

    private static final Instant NOW = Instant.parse("2026-11-09T06:00:00.123456Z");
    private static final SubmissionRules RULES =
            new SubmissionRules(
                    5,
                    new CooldownSchedule(
                            List.of(
                                    Duration.ofHours(1),
                                    Duration.ofHours(24),
                                    Duration.ofHours(72),
                                    Duration.ofDays(7))));

    @Autowired private KycApplicationRepository repository;
    @Autowired private PanHmac panHmac;
    @Autowired private DSLContext dsl;
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private ConstraintRegistry constraints;

    private final UUID customer = UUID.randomUUID();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "kyc");
    }

    private PanHmac.Digest pan(String pan) {
        return panHmac.digest(Pan.parse(pan));
    }

    @Test
    void insertsASubmittedApplicationAndReadsItBack() {
        KycApplication application = KycApplication.submit(customer, NOW);

        assertThat(repository.insertIfNoneOpen(application, pan("ABCPE1234F"))).isTrue();

        KycApplication latest = new KycHistory(repository.history(customer)).latest().orElseThrow();
        assertThat(latest.id()).isEqualTo(application.id());
        assertThat(latest.customerId()).isEqualTo(customer);
        assertThat(latest.status()).isEqualTo(KycStatus.SUBMITTED);
        assertThat(latest.rejectionReason()).isEmpty();
        assertThat(latest.submittedAt()).isEqualTo(NOW);
        assertThat(latest.decidedAt()).isEmpty();
    }

    @Test
    void storesThePanHmacAndItsKeyId() {
        KycApplication application = KycApplication.submit(customer, NOW);
        PanHmac.Digest digest = pan("ABCPE1234F");

        repository.insertIfNoneOpen(application, digest);

        var row =
                dsl.select(KYC_APPLICATION.PAN_HMAC, KYC_APPLICATION.PAN_HMAC_KEY_ID)
                        .from(KYC_APPLICATION)
                        .where(KYC_APPLICATION.ID.eq(application.id()))
                        .fetchSingle();
        assertThat(new PanHmac.Digest(row.value1(), row.value2())).isEqualTo(digest);
    }

    @Test
    void doesNotInsertASecondOpenApplicationForTheSameCustomer() {
        KycApplication first = KycApplication.submit(customer, NOW);
        repository.insertIfNoneOpen(first, pan("ABCPE1234F"));

        boolean inserted =
                repository.insertIfNoneOpen(
                        KycApplication.submit(customer, NOW.plusSeconds(1)), pan("ABCPE1234F"));

        assertThat(inserted).isFalse();
        assertThat(openApplications(customer)).isEqualTo(1);
        assertThat(new KycHistory(repository.history(customer)).latest().orElseThrow().id())
                .isEqualTo(first.id());
    }

    @Test
    void insertsForTwoCustomersWithTheSamePan() {
        UUID other = UUID.randomUUID();

        assertThat(
                        repository.insertIfNoneOpen(
                                KycApplication.submit(customer, NOW), pan("ABCPE1234F")))
                .isTrue();
        assertThat(
                        repository.insertIfNoneOpen(
                                KycApplication.submit(other, NOW), pan("ABCPE1234F")))
                .isTrue();
    }

    @Test
    void insertsAgainAfterARejection() {
        new KycRows(dsl)
                .rejected(
                        customer,
                        NOW.minus(2, ChronoUnit.DAYS),
                        NOW.minus(1, ChronoUnit.DAYS),
                        RejectionReason.IDENTITY_MISMATCH);

        assertThat(
                        repository.insertIfNoneOpen(
                                KycApplication.submit(customer, NOW), pan("ABCPE1234F")))
                .isTrue();
    }

    @Test
    void theLoserOfARaceWaitsForTheWinnerThenInsertsNothing() throws Exception {
        TransactionStatus winner = transactions.getTransaction(new DefaultTransactionDefinition());
        CompletableFuture<Boolean> loser;
        try {
            repository.insertIfNoneOpen(KycApplication.submit(customer, NOW), pan("ABCPE1234F"));

            loser =
                    CompletableFuture.supplyAsync(
                            () ->
                                    new TransactionTemplate(transactions)
                                            .execute(
                                                    tx ->
                                                            repository.insertIfNoneOpen(
                                                                    KycApplication.submit(
                                                                            customer,
                                                                            NOW.plusSeconds(1)),
                                                                    pan("ABCPE1234F"))));
            // Blocked on the winner's uncommitted row, not yet decided.
            ServicePostgres.awaitLockWait("kyc");
            assertThat(loser).isNotDone();
        } finally {
            transactions.commit(winner);
        }

        assertThat(loser.get(10, TimeUnit.SECONDS)).isFalse();
        assertThat(openApplications(customer)).isEqualTo(1);
    }

    @Test
    void theLoserInsertsIfTheWinnerRollsBack() throws Exception {
        TransactionStatus winner = transactions.getTransaction(new DefaultTransactionDefinition());
        CompletableFuture<Boolean> loser;
        try {
            repository.insertIfNoneOpen(KycApplication.submit(customer, NOW), pan("ABCPE1234F"));
            loser =
                    CompletableFuture.supplyAsync(
                            () ->
                                    new TransactionTemplate(transactions)
                                            .execute(
                                                    tx ->
                                                            repository.insertIfNoneOpen(
                                                                    KycApplication.submit(
                                                                            customer,
                                                                            NOW.plusSeconds(1)),
                                                                    pan("ABCPE1234F"))));
            ServicePostgres.awaitLockWait("kyc");
        } finally {
            transactions.rollback(winner);
        }

        assertThat(loser.get(10, TimeUnit.SECONDS)).isTrue();
        assertThat(openApplications(customer)).isEqualTo(1);
    }

    @Test
    void theTableChecksRefuseADecidedApplicationInserted() {
        KycApplication rejected =
                KycApplication.restore(
                        UUID.randomUUID(),
                        customer,
                        KycStatus.REJECTED,
                        RejectionReason.IDENTITY_MISMATCH,
                        NOW,
                        NOW.plusSeconds(1));

        // No guard in the repository: the CHECK constraints are the backstop.
        assertThatThrownBy(() -> repository.insertIfNoneOpen(rejected, pan("ABCPE1234F")))
                .hasMessageContaining("ck_kyc_application_");
    }

    @Test
    void refusesTimestampsFinerThanTheColumn() {
        KycApplication application = KycApplication.submit(customer, NOW.plusNanos(1));

        assertThatThrownBy(() -> repository.insertIfNoneOpen(application, pan("ABCPE1234F")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("microsecond");
    }

    @Test
    void anotherViolationStillFailsAndIsClassifiedAsABreach() {
        KycApplication application = KycApplication.submit(customer, NOW);
        repository.insertIfNoneOpen(application, pan("ABCPE1234F"));
        // Same id, another Customer: only the primary key can object.
        KycApplication sameId =
                KycApplication.restore(
                        application.id(), UUID.randomUUID(), KycStatus.SUBMITTED, null, NOW, null);

        assertThatThrownBy(() -> repository.insertIfNoneOpen(sameId, pan("ABCPE1234F")))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(
                        e -> {
                            ConstraintViolation violation = ConstraintViolation.of(e).orElseThrow();
                            assertThat(violation.constraint()).isEqualTo("pk_kyc_application");
                            assertThat(constraints.categoryOf(violation.constraint()))
                                    .isEqualTo(ConstraintCategory.INVARIANT_BREACH);
                        });
    }

    @Test
    void latestIsEmptyWithoutApplications() {
        assertThat(new KycHistory(repository.history(customer)).latest()).isEmpty();
    }

    @Test
    void latestIsTheMostRecentlySubmittedAndRestoresTheOutcome() {
        KycRows rows = new KycRows(dsl);
        rows.rejected(
                customer,
                NOW.minus(3, ChronoUnit.DAYS),
                NOW.minus(3, ChronoUnit.DAYS),
                RejectionReason.IDENTITY_MISMATCH);
        UUID latest =
                rows.rejected(
                        customer,
                        NOW.minus(1, ChronoUnit.DAYS),
                        NOW,
                        RejectionReason.PAN_INOPERATIVE);
        rows.rejected(
                UUID.randomUUID(),
                NOW.plusSeconds(60),
                NOW.plusSeconds(61),
                RejectionReason.IDENTITY_MISMATCH);

        KycApplication application =
                new KycHistory(repository.history(customer)).latest().orElseThrow();

        assertThat(application.id()).isEqualTo(latest);
        assertThat(application.status()).isEqualTo(KycStatus.REJECTED);
        assertThat(application.rejectionReason()).contains(RejectionReason.PAN_INOPERATIVE);
        assertThat(application.decidedAt()).contains(NOW);
    }

    @Test
    void historyIsEmptyForANewCustomer() {
        assertThat(new KycHistory(repository.history(customer)).checkSubmission(NOW, RULES))
                .isInstanceOf(SubmissionCheck.Allowed.class);
    }

    @Test
    void historyHoldsTheCustomersApplications() {
        KycRows rows = new KycRows(dsl);
        Instant decided = NOW.minus(30, ChronoUnit.MINUTES);
        rows.rejected(
                customer, decided.minusSeconds(60), decided, RejectionReason.IDENTITY_MISMATCH);

        // Restored with decidedAt: one rejection 30 minutes ago is still in its 1h Cooldown.
        assertThat(new KycHistory(repository.history(customer)).checkSubmission(NOW, RULES))
                .isEqualTo(new SubmissionCheck.Cooldown(decided.plus(Duration.ofHours(1))));
    }

    @Test
    void historyCountsEveryRejection() {
        KycRows rows = new KycRows(dsl);
        for (int i = 5; i >= 1; i--) {
            Instant at = NOW.minus(i * 10L, ChronoUnit.DAYS);
            rows.rejected(customer, at, at.plusSeconds(1), RejectionReason.IDENTITY_MISMATCH);
        }

        assertThat(new KycHistory(repository.history(customer)).checkSubmission(NOW, RULES))
                .isInstanceOf(SubmissionCheck.ReviewRequired.class);
    }

    @Test
    void historyIgnoresOtherCustomers() {
        UUID other = UUID.randomUUID();
        new KycRows(dsl).verified(other, NOW.minusSeconds(120), NOW.minusSeconds(60));

        assertThat(new KycHistory(repository.history(customer)).checkSubmission(NOW, RULES))
                .isInstanceOf(SubmissionCheck.Allowed.class);
        assertThat(new KycHistory(repository.history(other)).checkSubmission(NOW, RULES))
                .isInstanceOf(SubmissionCheck.AlreadyVerified.class);
    }

    // ---- Deciding (#10) ----

    @Test
    void findsAnApplicationById() {
        KycApplication application = KycApplication.submit(customer, NOW);
        repository.insertIfNoneOpen(application, pan(randomPan()));

        assertThat(repository.find(application.id()))
                .hasValueSatisfying(a -> assertThat(a.id()).isEqualTo(application.id()));
        assertThat(repository.find(UUID.randomUUID())).isEmpty();
    }

    @Test
    void decideRecordsAVerification() {
        KycApplication application = submitted(randomPan());
        Instant answered = NOW.plusSeconds(3);

        assertThat(repository.decide(application.verify(answered))).isTrue();

        KycApplication stored = repository.find(application.id()).orElseThrow();
        assertThat(stored.status()).isEqualTo(KycStatus.VERIFIED);
        assertThat(stored.rejectionReason()).isEmpty();
        assertThat(stored.decidedAt()).contains(answered);
    }

    @Test
    void decideRecordsARejectionWithItsReason() {
        KycApplication application = submitted(randomPan());

        assertThat(
                        repository.decide(
                                application.reject(
                                        RejectionReason.PAN_INOPERATIVE, NOW.plusSeconds(3))))
                .isTrue();

        KycApplication stored = repository.find(application.id()).orElseThrow();
        assertThat(stored.status()).isEqualTo(KycStatus.REJECTED);
        assertThat(stored.rejectionReason()).contains(RejectionReason.PAN_INOPERATIVE);
    }

    /** Guarded by WHERE status = 'SUBMITTED': the second decision changes nothing. */
    @Test
    void anAlreadyDecidedApplicationIsNotDecidedAgain() {
        KycApplication application = submitted(randomPan());
        repository.decide(application.verify(NOW.plusSeconds(3)));

        assertThat(
                        repository.decide(
                                application.reject(
                                        RejectionReason.IDENTITY_MISMATCH, NOW.plusSeconds(9))))
                .isFalse();

        KycApplication stored = repository.find(application.id()).orElseThrow();
        assertThat(stored.status()).isEqualTo(KycStatus.VERIFIED);
        assertThat(stored.decidedAt()).contains(NOW.plusSeconds(3));
    }

    @Test
    void decidingAnOpenApplicationFailsBeforeAnySql() {
        KycApplication application = submitted(randomPan());

        assertThatThrownBy(() -> repository.decide(application))
                .isInstanceOf(NoSuchElementException.class);
        assertThat(repository.find(application.id()).orElseThrow().isOpen()).isTrue();
    }

    @Test
    void aFreshPanIsNotVerified() {
        String freshPan = randomPan();
        submitted(freshPan);

        assertThat(repository.panAlreadyVerified(pan(freshPan))).isFalse();
    }

    @Test
    void anotherCustomersVerifiedApplicationWithTheSamePanIsFound() {
        String samePan = randomPan();
        KycApplication other = submitted(UUID.randomUUID(), samePan);
        repository.decide(other.verify(NOW.plusSeconds(1)));
        submitted(samePan);

        assertThat(repository.panAlreadyVerified(pan(samePan))).isTrue();
    }

    /** Only Verified applications count: a PAN may be Submitted or Rejected more than once. */
    @Test
    void submittedOrRejectedApplicationsWithTheSamePanDoNotCount() {
        String samePan = randomPan();
        KycApplication rejected = submitted(UUID.randomUUID(), samePan);
        repository.decide(rejected.reject(RejectionReason.IDENTITY_MISMATCH, NOW.plusSeconds(1)));
        submitted(UUID.randomUUID(), samePan);
        submitted(samePan);

        assertThat(repository.panAlreadyVerified(pan(samePan))).isFalse();
    }

    /**
     * The race the check-first can lose: the index refuses the second Verified row. The violation
     * propagates, so the event is retried, and the retry's check finds the winner.
     */
    @Test
    void theIndexRefusesASecondVerificationOfTheSamePan() {
        String samePan = randomPan();
        KycApplication first = submitted(UUID.randomUUID(), samePan);
        KycApplication second = submitted(samePan);
        repository.decide(first.verify(NOW.plusSeconds(1)));

        assertThatThrownBy(() -> repository.decide(second.verify(NOW.plusSeconds(2))))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(
                        e -> {
                            ConstraintViolation violation = ConstraintViolation.of(e).orElseThrow();
                            assertThat(violation.constraint())
                                    .isEqualTo("uq_kyc_application_verified_pan");
                            assertThat(constraints.categoryOf(violation.constraint()))
                                    .isEqualTo(ConstraintCategory.EXPECTED);
                        });
    }

    private KycApplication submitted(String pan) {
        return submitted(customer, pan);
    }

    private KycApplication submitted(UUID customerId, String pan) {
        KycApplication application = KycApplication.submit(customerId, NOW);
        assertThat(repository.insertIfNoneOpen(application, pan(pan))).isTrue();
        return application;
    }

    /** Verified rows outlive a test, so each test that verifies uses its own PAN. */
    private static String randomPan() {
        java.util.concurrent.ThreadLocalRandom random =
                java.util.concurrent.ThreadLocalRandom.current();
        return "ABCP%c%04d%c"
                .formatted(
                        (char) ('A' + random.nextInt(26)),
                        // Not 0000 or 9999: the simulator's special digits.
                        1 + random.nextInt(9998),
                        (char) ('A' + random.nextInt(25)));
    }

    private int openApplications(UUID customerId) {
        return dsl.fetchCount(
                KYC_APPLICATION,
                KYC_APPLICATION
                        .CUSTOMER_ID
                        .eq(customerId)
                        .and(KYC_APPLICATION.STATUS.eq(KycStatus.SUBMITTED)));
    }
}
