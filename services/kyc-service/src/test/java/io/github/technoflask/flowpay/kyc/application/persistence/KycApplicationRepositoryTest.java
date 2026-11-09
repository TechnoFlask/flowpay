package io.github.technoflask.flowpay.kyc.application.persistence;

import static io.github.technoflask.flowpay.kyc.jooq.tables.KycApplication.KYC_APPLICATION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.technoflask.flowpay.kyc.application.crypto.PanHmac;
import io.github.technoflask.flowpay.kyc.application.domain.CooldownSchedule;
import io.github.technoflask.flowpay.kyc.application.domain.KycApplication;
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

        KycApplication latest = repository.latest(customer).orElseThrow();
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
        assertThat(repository.latest(customer).orElseThrow().id()).isEqualTo(first.id());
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
            Thread.sleep(300);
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
            Thread.sleep(300);
        } finally {
            transactions.rollback(winner);
        }

        assertThat(loser.get(10, TimeUnit.SECONDS)).isTrue();
        assertThat(openApplications(customer)).isEqualTo(1);
    }

    @Test
    void refusesToInsertADecidedApplication() {
        KycApplication rejected =
                KycApplication.restore(
                        UUID.randomUUID(),
                        customer,
                        KycStatus.REJECTED,
                        RejectionReason.IDENTITY_MISMATCH,
                        NOW,
                        NOW.plusSeconds(1));

        assertThatThrownBy(() -> repository.insertIfNoneOpen(rejected, pan("ABCPE1234F")))
                .isInstanceOf(IllegalArgumentException.class);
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
        assertThat(repository.latest(customer)).isEmpty();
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

        KycApplication application = repository.latest(customer).orElseThrow();

        assertThat(application.id()).isEqualTo(latest);
        assertThat(application.status()).isEqualTo(KycStatus.REJECTED);
        assertThat(application.rejectionReason()).contains(RejectionReason.PAN_INOPERATIVE);
        assertThat(application.decidedAt()).contains(NOW);
    }

    @Test
    void historyIsEmptyForANewCustomer() {
        assertThat(repository.history(customer).checkSubmission(NOW, RULES))
                .isInstanceOf(SubmissionCheck.Allowed.class);
    }

    @Test
    void historyHoldsTheCustomersApplications() {
        KycRows rows = new KycRows(dsl);
        Instant decided = NOW.minus(30, ChronoUnit.MINUTES);
        rows.rejected(
                customer, decided.minusSeconds(60), decided, RejectionReason.IDENTITY_MISMATCH);

        // Restored with decidedAt: one rejection 30 minutes ago is still in its 1h Cooldown.
        assertThat(repository.history(customer).checkSubmission(NOW, RULES))
                .isEqualTo(new SubmissionCheck.Cooldown(decided.plus(Duration.ofHours(1))));
    }

    @Test
    void historyCountsEveryRejection() {
        KycRows rows = new KycRows(dsl);
        for (int i = 5; i >= 1; i--) {
            Instant at = NOW.minus(i * 10L, ChronoUnit.DAYS);
            rows.rejected(customer, at, at.plusSeconds(1), RejectionReason.IDENTITY_MISMATCH);
        }

        assertThat(repository.history(customer).checkSubmission(NOW, RULES))
                .isInstanceOf(SubmissionCheck.ReviewRequired.class);
    }

    @Test
    void historyIgnoresOtherCustomers() {
        UUID other = UUID.randomUUID();
        new KycRows(dsl).verified(other, NOW.minusSeconds(120), NOW.minusSeconds(60));

        assertThat(repository.history(customer).checkSubmission(NOW, RULES))
                .isInstanceOf(SubmissionCheck.Allowed.class);
        assertThat(repository.history(other).checkSubmission(NOW, RULES))
                .isInstanceOf(SubmissionCheck.AlreadyVerified.class);
    }

    private int openApplications(UUID customerId) {
        return dsl.fetchCount(
                KYC_APPLICATION,
                KYC_APPLICATION
                        .CUSTOMER_ID
                        .eq(customerId)
                        .and(KYC_APPLICATION.STATUS.eq(KycStatus.SUBMITTED.name())));
    }
}
