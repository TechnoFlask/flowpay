package io.github.technoflask.flowpay.kyc.application.usecase;

import static io.github.technoflask.flowpay.kyc.application.usecase.FixedClock.NOW_MICROS;
import static io.github.technoflask.flowpay.kyc.jooq.tables.KycApplication.KYC_APPLICATION;
import static io.github.technoflask.flowpay.kyc.jooq.tables.KycEvidence.KYC_EVIDENCE;
import static io.github.technoflask.flowpay.kyc.jooq.tables.Outbox.OUTBOX;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import io.github.technoflask.flowpay.kyc.application.crypto.EvidenceCipher;
import io.github.technoflask.flowpay.kyc.application.crypto.PanHmac;
import io.github.technoflask.flowpay.kyc.application.domain.DateOfBirth;
import io.github.technoflask.flowpay.kyc.application.domain.IdentityDetails;
import io.github.technoflask.flowpay.kyc.application.domain.InvalidIdentityDetailException;
import io.github.technoflask.flowpay.kyc.application.domain.KycApplication;
import io.github.technoflask.flowpay.kyc.application.domain.KycHistory;
import io.github.technoflask.flowpay.kyc.application.domain.KycStatus;
import io.github.technoflask.flowpay.kyc.application.domain.LegalName;
import io.github.technoflask.flowpay.kyc.application.domain.Pan;
import io.github.technoflask.flowpay.kyc.application.domain.RejectionReason;
import io.github.technoflask.flowpay.kyc.application.domain.SubmissionCheck;
import io.github.technoflask.flowpay.kyc.application.persistence.KycApplicationRepository;
import io.github.technoflask.flowpay.kyc.application.persistence.KycEvidenceRepository;
import io.github.technoflask.flowpay.kyc.application.persistence.KycRows;
import io.github.technoflask.flowpay.kyc.jooq.tables.records.OutboxRecord;
import io.github.technoflask.flowpay.platform.outbox.Outbox;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@Import(FixedClock.class)
class SubmitKycApplicationTest {

    private static final LocalDate DATE_OF_BIRTH = LocalDate.of(1990, 4, 12);

    @Autowired private SubmitKycApplication submit;
    @Autowired private KycApplicationRepository applications;
    @Autowired private KycEvidenceRepository evidence;
    @Autowired private EvidenceCipher cipher;
    @Autowired private PanHmac panHmac;
    @Autowired private DSLContext dsl;
    @Autowired private PlatformTransactionManager transactions;
    @MockitoSpyBean private Outbox outbox;

    private final JsonMapper json = JsonMapper.builder().build();
    private UUID customer;
    private KycRows rows;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "kyc");
    }

    @BeforeEach
    void newCustomer() {
        customer = UUID.randomUUID();
        rows = new KycRows(dsl);
    }

    private SubmitKycApplication.Command command(String pan) {
        return new SubmitKycApplication.Command(
                customer, "  Ananya   Verma ", DATE_OF_BIRTH.toString(), pan);
    }

    private KycApplication submitted(SubmitKycApplication.Result result) {
        assertThat(result).isInstanceOf(SubmitKycApplication.Submitted.class);
        return ((SubmitKycApplication.Submitted) result).application();
    }

    private void assertRefused(SubmitKycApplication.Result result, SubmissionCheck.Refusal why) {
        assertThat(result).isEqualTo(new SubmitKycApplication.Refused(why));
    }

    private int applicationsOf(UUID customerId) {
        return dsl.fetchCount(KYC_APPLICATION, KYC_APPLICATION.CUSTOMER_ID.eq(customerId));
    }

    private int evidenceOf(UUID customerId) {
        return dsl.fetchCount(
                KYC_EVIDENCE,
                KYC_EVIDENCE.APPLICATION_ID.in(
                        DSL.select(KYC_APPLICATION.ID)
                                .from(KYC_APPLICATION)
                                .where(KYC_APPLICATION.CUSTOMER_ID.eq(customerId))));
    }

    private int eventsOf(UUID customerId) {
        return dsl.fetchCount(
                OUTBOX, DSL.condition("payload->>'customerId' = {0}", customerId.toString()));
    }

    @Test
    void submitsAnOpenApplication() {
        KycApplication application = submitted(submit.handle(command("ABCPE1234F")));

        assertThat(application.status()).isEqualTo(KycStatus.SUBMITTED);
        assertThat(application.customerId()).isEqualTo(customer);
        // Truncated to what the column keeps, so the response matches the row.
        assertThat(application.submittedAt()).isEqualTo(NOW_MICROS);
        KycApplication stored =
                new KycHistory(applications.history(customer)).latest().orElseThrow();
        assertThat(stored.id()).isEqualTo(application.id());
        assertThat(stored.submittedAt()).isEqualTo(application.submittedAt());
    }

    @Test
    void storesTheNormalisedDetailsAsEvidenceSealedForTheApplication() {
        KycApplication application = submitted(submit.handle(command(" abcpe1234f ")));

        IdentityDetails opened =
                cipher.open(application.id(), evidence.find(application.id()).orElseThrow());
        assertThat(opened)
                .isEqualTo(
                        new IdentityDetails(
                                LegalName.parse("Ananya Verma"),
                                new DateOfBirth(DATE_OF_BIRTH),
                                Pan.parse("ABCPE1234F")));
    }

    @Test
    void storesTheHmacOfTheNormalisedPan() {
        KycApplication application = submitted(submit.handle(command(" abcpe1234f ")));

        PanHmac.Digest expected = panHmac.digest(Pan.parse("ABCPE1234F"));
        var row =
                dsl.select(KYC_APPLICATION.PAN_HMAC, KYC_APPLICATION.PAN_HMAC_KEY_ID)
                        .from(KYC_APPLICATION)
                        .where(KYC_APPLICATION.ID.eq(application.id()))
                        .fetchSingle();
        assertThat(new PanHmac.Digest(row.value1(), row.value2())).isEqualTo(expected);
    }

    @Test
    void announcesTheSubmissionWithIdsOnly() {
        KycApplication application = submitted(submit.handle(command("ABCPE1234F")));

        OutboxRecord event =
                dsl.selectFrom(OUTBOX).where(OUTBOX.AGGREGATE_ID.eq(application.id())).fetchOne();
        assertThat(event).isNotNull();
        assertThat(event.getAggregateType()).isEqualTo("application");
        assertThat(event.getType()).isEqualTo("flowpay.kyc.KycApplicationSubmitted");
        assertThat(event.getEventVersion()).isEqualTo((short) 1);
        // Exactly these two fields: no PII leaves the service (D6).
        assertThat(json.readTree(event.getPayload().data()))
                .isEqualTo(
                        json.valueToTree(
                                Map.of(
                                        "applicationId", application.id().toString(),
                                        "customerId", customer.toString())));
    }

    @Test
    void countsTheAgeOnTheDateInIndia() {
        // NOW is 9 November in UTC but already 10 November in India: 18 there, 17 in UTC.
        String eighteenInIndia = "2008-11-10";

        submitted(
                submit.handle(
                        new SubmitKycApplication.Command(
                                customer, "Ananya Verma", eighteenInIndia, "ABCPE1234F")));
    }

    @Test
    void rejectsInvalidDetailsAndWritesNothing() {
        String seventeenInIndia = "2008-11-11";

        assertThatThrownBy(() -> submit.handle(command("ABCCE1234F")))
                .isInstanceOfSatisfying(
                        InvalidIdentityDetailException.class,
                        e -> assertThat(e.field()).isEqualTo("pan"));
        assertThatThrownBy(
                        () ->
                                submit.handle(
                                        new SubmitKycApplication.Command(
                                                customer,
                                                "Ananya Verma",
                                                seventeenInIndia,
                                                "ABCPE1234F")))
                .isInstanceOfSatisfying(
                        InvalidIdentityDetailException.class,
                        e -> assertThat(e.field()).isEqualTo("dateOfBirth"));
        assertThat(applicationsOf(customer)).isZero();
    }

    @Test
    void refusesAnAlreadyVerifiedCustomer() {
        rows.verified(
                customer,
                NOW_MICROS.minus(Duration.ofDays(10)),
                NOW_MICROS.minus(Duration.ofDays(9)));

        assertRefused(submit.handle(command("ABCPE1234F")), new SubmissionCheck.AlreadyVerified());
        assertThat(applicationsOf(customer)).isEqualTo(1);
        assertThat(eventsOf(customer)).isZero();
    }

    @Test
    void refusesAfterTheReviewCapOfFiveRejections() {
        for (int i = 5; i >= 1; i--) {
            Instant decided = NOW_MICROS.minus(Duration.ofDays(30L * i));
            rows.rejected(
                    customer, decided.minusSeconds(60), decided, RejectionReason.IDENTITY_MISMATCH);
        }

        assertRefused(submit.handle(command("ABCPE1234F")), new SubmissionCheck.ReviewRequired());
        assertThat(applicationsOf(customer)).isEqualTo(5);
        assertThat(eventsOf(customer)).isZero();
    }

    @Test
    void refusesASecondOpenApplicationAndWritesNothing() {
        submitted(submit.handle(command("ABCPE1234F")));

        assertRefused(submit.handle(command("ABCPE1234F")), new SubmissionCheck.ApplicationOpen());
        assertThat(applicationsOf(customer)).isEqualTo(1);
        assertThat(evidenceOf(customer)).isEqualTo(1);
        assertThat(eventsOf(customer)).isEqualTo(1);
    }

    @Test
    void refusesDuringTheCooldownUntilItEnds() {
        Instant decided = NOW_MICROS.minus(Duration.ofMinutes(30));
        rows.rejected(customer, decided.minusSeconds(60), decided, RejectionReason.PAN_INOPERATIVE);

        // The first rejection's step is 1h.
        assertRefused(
                submit.handle(command("ABCPE1234F")),
                new SubmissionCheck.Cooldown(decided.plus(Duration.ofHours(1))));
        assertThat(eventsOf(customer)).isZero();
    }

    @Test
    void acceptsOnceTheCooldownIsOver() {
        Instant decided = NOW_MICROS.minus(Duration.ofHours(2));
        rows.rejected(customer, decided.minusSeconds(60), decided, RejectionReason.PAN_INOPERATIVE);

        submitted(submit.handle(command("ABCPE1234F")));
        assertThat(eventsOf(customer)).isEqualTo(1);
    }

    @Test
    void theLoserOfARaceIsRefusedAsApplicationOpenAndWritesNothing() throws Exception {
        TransactionStatus winner = transactions.getTransaction(new DefaultTransactionDefinition());
        CompletableFuture<SubmitKycApplication.Result> loser;
        try {
            applications.insertIfNoneOpen(
                    KycApplication.submit(customer, NOW_MICROS),
                    panHmac.digest(Pan.parse("ABCPE1234F")));

            // Its history read does not see the uncommitted winner, so it passes the checks and
            // then blocks on the winner's row in the index.
            loser = CompletableFuture.supplyAsync(() -> submit.handle(command("ABCPE1234F")));
            ServicePostgres.awaitLockWait("kyc");
            assertThat(loser).isNotDone();
        } finally {
            transactions.commit(winner);
        }

        assertRefused(loser.get(10, TimeUnit.SECONDS), new SubmissionCheck.ApplicationOpen());
        assertThat(applicationsOf(customer)).isEqualTo(1);
        assertThat(evidenceOf(customer)).isZero();
        assertThat(eventsOf(customer)).isZero();
    }

    @Test
    void aFailedEventAppendRollsBackTheApplicationAndEvidence() {
        doThrow(new IllegalStateException("outbox down")).when(outbox).append(any());

        assertThatThrownBy(() -> submit.handle(command("ABCPE1234F"))).hasMessage("outbox down");
        assertThat(applicationsOf(customer)).isZero();
        assertThat(evidenceOf(customer)).isZero();
    }

    @Test
    void theCommandDoesNotPrintTheDetails() {
        assertThat(command("ABCPE1234F").toString())
                .doesNotContain("Ananya", "1990", "ABCPE1234F")
                .contains(customer.toString());
    }
}
