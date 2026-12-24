package io.github.technoflask.flowpay.kyc.application.usecase;

import static io.github.technoflask.flowpay.kyc.application.usecase.FixedClock.NOW_MICROS;
import static io.github.technoflask.flowpay.kyc.jooq.tables.Outbox.OUTBOX;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.technoflask.flowpay.kyc.application.domain.KycApplication;
import io.github.technoflask.flowpay.kyc.application.domain.KycHistory;
import io.github.technoflask.flowpay.kyc.application.domain.KycStatus;
import io.github.technoflask.flowpay.kyc.application.domain.RejectionReason;
import io.github.technoflask.flowpay.kyc.application.persistence.KycApplicationRepository;
import io.github.technoflask.flowpay.kyc.application.persistence.KycRows;
import io.github.technoflask.flowpay.kyc.application.registry.IdentityRegistry;
import io.github.technoflask.flowpay.kyc.application.registry.IdentityRegistryUnavailableException;
import io.github.technoflask.flowpay.kyc.application.registry.RegistryAnswer.Confirmed;
import io.github.technoflask.flowpay.kyc.application.registry.RegistryAnswer.Denied;
import io.github.technoflask.flowpay.kyc.jooq.tables.records.OutboxRecord;
import io.github.technoflask.flowpay.platform.events.ConsumedEvent;
import io.github.technoflask.flowpay.platform.events.NonRetryableEventException;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * The verification use case against the real schema, with the registry stubbed. The two steps are
 * called directly, as the dispatcher would: prepare outside a transaction, handle inside one.
 */
@SpringBootTest
@Import(FixedClock.class)
class VerifyKycApplicationTest {

    @Autowired private VerifyKycApplication verify;
    @Autowired private SubmitKycApplication submit;
    @Autowired private KycApplicationRepository applications;
    @Autowired private TransactionTemplate transaction;
    @Autowired private DSLContext dsl;
    @MockitoBean private IdentityRegistry registry;

    private final JsonMapper json = JsonMapper.builder().build();
    private UUID customer;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "kyc");
    }

    @BeforeEach
    void newCustomer() {
        customer = UUID.randomUUID();
    }

    @Test
    void aConfirmedApplicationIsVerifiedAndAnnouncedWithoutPii() {
        when(registry.check(any())).thenReturn(new Confirmed());
        KycApplication application = submitted(randomPan());

        run(application);

        KycApplication stored = applications.find(application.id()).orElseThrow();
        assertThat(stored.status()).isEqualTo(KycStatus.VERIFIED);
        assertThat(stored.decidedAt()).contains(NOW_MICROS);
        OutboxRecord event = onlyDecisionEvent(application);
        assertThat(event.getType()).isEqualTo("flowpay.kyc.KycVerified");
        assertThat(event.getEventVersion()).isEqualTo((short) 1);
        assertThat(event.getAggregateType()).isEqualTo("application");
        // Exactly these fields (Q1): no name, PAN, date of birth or phone.
        assertThat(json.readTree(event.getPayload().data()))
                .isEqualTo(
                        json.valueToTree(
                                Map.of(
                                        "customerId", customer.toString(),
                                        "verifiedAt", NOW_MICROS.toString())));
    }

    @Test
    void aDeniedApplicationIsRejectedAndAnnouncedWithoutTheReason() {
        when(registry.check(any())).thenReturn(new Denied(RejectionReason.PAN_INOPERATIVE));
        KycApplication application = submitted(randomPan());

        run(application);

        KycApplication stored = applications.find(application.id()).orElseThrow();
        assertThat(stored.status()).isEqualTo(KycStatus.REJECTED);
        assertThat(stored.rejectionReason()).contains(RejectionReason.PAN_INOPERATIVE);
        OutboxRecord event = onlyDecisionEvent(application);
        assertThat(event.getType()).isEqualTo("flowpay.kyc.KycRejected");
        // No reason (Q2): the Customer reads it from GET /current, which applies visibility.
        assertThat(json.readTree(event.getPayload().data()))
                .isEqualTo(
                        json.valueToTree(
                                Map.of(
                                        "customerId", customer.toString(),
                                        "rejectedAt", NOW_MICROS.toString())));
    }

    @Test
    void aPanVerifiedForSomeoneElseIsRejectedAsADuplicate() {
        when(registry.check(any())).thenReturn(new Confirmed());
        String pan = randomPan();
        UUID owner = customer;
        run(submitted(pan));
        customer = UUID.randomUUID();
        KycApplication second = submitted(pan);

        run(second);

        KycApplication stored = applications.find(second.id()).orElseThrow();
        assertThat(stored.status()).isEqualTo(KycStatus.REJECTED);
        assertThat(stored.rejectionReason()).contains(RejectionReason.DUPLICATE_PAN);
        assertThat(onlyDecisionEvent(second).getType()).isEqualTo("flowpay.kyc.KycRejected");
        assertThat(new KycHistory(applications.history(owner)).latest().orElseThrow().status())
                .isEqualTo(KycStatus.VERIFIED);
    }

    @Test
    void theFifthRejectionAlsoAnnouncesReviewRequired() {
        when(registry.check(any())).thenReturn(new Denied(RejectionReason.IDENTITY_MISMATCH));
        KycRows rows = new KycRows(dsl);
        for (int i = 4; i >= 1; i--) {
            Instant at = NOW_MICROS.minus(i * 30L, ChronoUnit.DAYS);
            rows.rejected(customer, at, at.plusSeconds(1), RejectionReason.IDENTITY_MISMATCH);
        }
        // Past every Cooldown, so the 5th submission is allowed.
        KycApplication fifth = submitted(randomPan());

        run(fifth);

        OutboxRecord review = event(fifth, "flowpay.kyc.KycReviewRequired");
        assertThat(review.getEventVersion()).isEqualTo((short) 1);
        assertThat(json.readTree(review.getPayload().data()))
                .isEqualTo(
                        json.valueToTree(
                                Map.of(
                                        "customerId", customer.toString(),
                                        "applicationId", fifth.id().toString(),
                                        "rejectionCount", 5,
                                        "reachedAt", NOW_MICROS.toString())));
    }

    @Test
    void anEarlierRejectionDoesNotAnnounceReviewRequired() {
        when(registry.check(any())).thenReturn(new Denied(RejectionReason.IDENTITY_MISMATCH));
        KycApplication first = submitted(randomPan());

        run(first);

        assertThat(eventsOf(first))
                .extracting(OutboxRecord::getType)
                .doesNotContain("flowpay.kyc.KycReviewRequired");
    }

    /** A technical failure never becomes Rejected: it propagates, and Kafka retries. */
    @Test
    void anUnavailableRegistryLeavesTheApplicationSubmitted() {
        when(registry.check(any())).thenThrow(new IdentityRegistryUnavailableException("down"));
        KycApplication application = submitted(randomPan());

        assertThatThrownBy(() -> verify.prepare(event(application)))
                .isInstanceOf(IdentityRegistryUnavailableException.class);

        assertThat(applications.find(application.id()).orElseThrow().status())
                .isEqualTo(KycStatus.SUBMITTED);
        assertThat(decisionEvents(application)).isEmpty();
    }

    /** A redelivered or re-driven event for a decided application asks the registry nothing. */
    @Test
    void anAlreadyDecidedApplicationIsSkippedWithoutAskingTheRegistry() {
        when(registry.check(any())).thenReturn(new Confirmed());
        KycApplication application = submitted(randomPan());
        run(application);
        org.mockito.Mockito.clearInvocations(registry);

        run(application);

        verify(registry, never()).check(any());
        assertThat(decisionEvents(application)).hasSize(1);
    }

    /** Decided by another delivery between the two steps: the second decision writes nothing. */
    @Test
    void aDecisionMadeBetweenTheStepsIsNotMadeAgain() {
        when(registry.check(any())).thenReturn(new Confirmed());
        KycApplication application = submitted(randomPan());
        ConsumedEvent<KycApplicationSubmitted> event = event(application);
        VerifyKycApplication.Prepared first = verify.prepare(event);
        VerifyKycApplication.Prepared second = verify.prepare(event);

        transaction.executeWithoutResult(s -> verify.handle(event, first));
        transaction.executeWithoutResult(s -> verify.handle(event, second));

        assertThat(decisionEvents(application)).hasSize(1);
    }

    @Test
    void anEventForAnUnknownApplicationCanNeverSucceed() {
        ConsumedEvent<KycApplicationSubmitted> event =
                event(new KycApplicationSubmitted(UUID.randomUUID(), customer));

        assertThatThrownBy(() -> verify.prepare(event))
                .isInstanceOf(NonRetryableEventException.class);
    }

    private void run(KycApplication application) {
        ConsumedEvent<KycApplicationSubmitted> event = event(application);
        VerifyKycApplication.Prepared prepared = verify.prepare(event);
        transaction.executeWithoutResult(s -> verify.handle(event, prepared));
    }

    private KycApplication submitted(String pan) {
        SubmitKycApplication.Result result =
                submit.handle(
                        new SubmitKycApplication.Command(
                                customer, "Ananya Verma", "1990-04-12", pan));
        assertThat(result).isInstanceOf(SubmitKycApplication.Submitted.class);
        return ((SubmitKycApplication.Submitted) result).application();
    }

    private static ConsumedEvent<KycApplicationSubmitted> event(KycApplication application) {
        return event(new KycApplicationSubmitted(application.id(), application.customerId()));
    }

    private static ConsumedEvent<KycApplicationSubmitted> event(KycApplicationSubmitted payload) {
        return new ConsumedEvent<>(
                UUID.randomUUID(),
                KycApplicationSubmitted.TYPE,
                KycApplicationSubmitted.VERSION,
                payload.applicationId().toString(),
                null,
                payload);
    }

    private List<OutboxRecord> eventsOf(KycApplication application) {
        return dsl.selectFrom(OUTBOX)
                .where(OUTBOX.AGGREGATE_ID.eq(application.id()))
                .orderBy(OUTBOX.ID)
                .fetch();
    }

    private List<OutboxRecord> decisionEvents(KycApplication application) {
        return eventsOf(application).stream()
                .filter(
                        e ->
                                e.getType().equals("flowpay.kyc.KycVerified")
                                        || e.getType().equals("flowpay.kyc.KycRejected"))
                .toList();
    }

    private OutboxRecord onlyDecisionEvent(KycApplication application) {
        List<OutboxRecord> events = decisionEvents(application);
        assertThat(events).hasSize(1);
        return events.getFirst();
    }

    private OutboxRecord event(KycApplication application, String type) {
        return eventsOf(application).stream()
                .filter(e -> e.getType().equals(type))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No " + type + " event"));
    }

    /** Verified rows outlive a test, so each application gets its own PAN. */
    private static String randomPan() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        return "ABCP%c%04d%c"
                .formatted(
                        (char) ('A' + random.nextInt(26)),
                        1 + random.nextInt(9998),
                        (char) ('A' + random.nextInt(25)));
    }
}
