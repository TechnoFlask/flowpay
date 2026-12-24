package io.github.technoflask.flowpay.payment.reconciliation.workflow;

import static io.github.technoflask.flowpay.payment.jooq.tables.ReconciliationRun.RECONCILIATION_RUN;
import static io.github.technoflask.flowpay.payment.reconciliation.domain.ReconciliationFixtures.line;
import static io.github.technoflask.flowpay.payment.reconciliation.domain.ReconciliationFixtures.paise;
import static io.github.technoflask.flowpay.payment.reconciliation.domain.ReconciliationFixtures.topUp;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import io.github.technoflask.flowpay.payment.reconciliation.domain.FindingKind;
import io.github.technoflask.flowpay.payment.reconciliation.domain.FindingStatus;
import io.github.technoflask.flowpay.payment.reconciliation.domain.LineCategory;
import io.github.technoflask.flowpay.payment.reconciliation.domain.Look;
import io.github.technoflask.flowpay.payment.reconciliation.domain.ProviderStatement;
import io.github.technoflask.flowpay.payment.reconciliation.domain.StoredFinding;
import io.github.technoflask.flowpay.payment.reconciliation.persistence.ReconciliationRepository;
import io.github.technoflask.flowpay.payment.reconciliation.usecase.ReconcileDay.Summary;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;
import io.github.technoflask.flowpay.payment.topup.persistence.TopUpRepository;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowFailedException;
import io.temporal.client.WorkflowOptions;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.jooq.DSLContext;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * #55's acceptance criteria, end to end: the day's workflow on Temporal's test server, the real
 * activities, use case and tables, with Stripe's side faked ({@link FakeStatement}, one line per
 * page, so every check pages). Each test checks its own day, so tests share the database without
 * seeing each other's findings.
 */
@SpringBootTest
@Import(ReconciliationAcceptanceTest.Fakes.class)
@ExtendWith(OutputCaptureExtension.class)
class ReconciliationAcceptanceTest {

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "payment");
    }

    @Autowired private WorkflowClient client;
    @Autowired private FakeStatement stripe;
    @Autowired private TopUpRepository topUps;
    @Autowired private ReconciliationRepository findings;
    @Autowired private DSLContext dsl;

    private String unknownCharge;
    private String fundedWithoutCharge;
    private String agreeing;

    @BeforeEach
    void names() {
        String run = UUID.randomUUID().toString().replace("-", "");
        unknownCharge = "pi_unknown" + run;
        fundedWithoutCharge = "pi_nocharge" + run;
        agreeing = "pi_ok" + run;
    }

    /**
     * AC 1: a charge with no matching Top-up, and a COMPLETED (FUNDED) Top-up with no Stripe
     * charge, are both reported. A pair that agrees is not.
     */
    @Test
    void reportsAMismatchInEachDirection(CapturedOutput output) {
        LocalDate day = LocalDate.parse("2026-01-11");
        mismatchedDay(day);

        Summary summary = check(day, Look.FIRST);

        assertThat(findings.findings(day))
                .extracting(
                        f -> f.finding().kind(),
                        f -> f.finding().reference(),
                        StoredFinding::status)
                .containsExactlyInAnyOrder(
                        tuple(FindingKind.CHARGE_UNKNOWN, unknownCharge, FindingStatus.OPEN),
                        tuple(FindingKind.CHARGE_MISSING, fundedWithoutCharge, FindingStatus.OPEN));
        assertThat(summary.mismatches()).hasSize(2);
        assertThat(output.getAll())
                .contains("Reconciliation of " + day, "2 mismatches with Stripe");
    }

    /** AC 2: re-running a day produces the same report, without duplicating a row. */
    @Test
    void reRunningADayProducesTheSameReport() {
        LocalDate day = LocalDate.parse("2026-01-12");
        mismatchedDay(day);

        Summary first = check(day, Look.FIRST);
        List<String> report = report(day);
        Summary second = check(day, Look.FIRST);

        assertThat(report(day)).isEqualTo(report).hasSize(2);
        assertThat(second).isEqualTo(first);
    }

    /** Fixed at Stripe overnight: the next run clears it, and keeps the row (S-24.6). */
    @Test
    void aMismatchThatIsGoneIsClearedNotDeleted() {
        LocalDate day = LocalDate.parse("2026-01-13");
        mismatchedDay(day);
        check(day, Look.FIRST);

        stripe.payments.put(
                fundedWithoutCharge, new ProviderStatement.Payment(true, paise(50_000)));
        Summary summary = check(day, Look.SECOND);

        StoredFinding missing = finding(day, FindingKind.CHARGE_MISSING);
        assertThat(missing.status()).isEqualTo(FindingStatus.CLEARED);
        assertThat(missing.clearedAt()).isNotNull();
        assertThat(finding(day, FindingKind.CHARGE_UNKNOWN).status()).isEqualTo(FindingStatus.OPEN);
        assertThat(summary.cleared()).isEqualTo(1);
    }

    /** A Top-up still moving is in flight on the first look and a mismatch on the second. */
    @Test
    void aTopUpStillMovingIsInFlightThenAMismatch() {
        LocalDate day = LocalDate.parse("2026-01-14");
        topUps.insertIfKeyIsNew(topUp(TopUpState.AWAITING_PAYMENT, agreeing, null, at(day)));
        stripe.add(at(day), line(LineCategory.CHARGE, "ch_" + agreeing, agreeing, 50_000));

        Summary first = check(day, Look.FIRST);
        assertThat(first.mismatches()).isEmpty();
        assertThat(first.inFlight()).isEqualTo(1);

        Summary second = check(day, Look.SECOND);
        assertThat(second.mismatches()).hasSize(1);
        assertThat(finding(day, FindingKind.CHARGE_UNEXPECTED).finding().inFlight()).isFalse();
    }

    /**
     * A run that can't finish alerts, stays unfinished, and clears nothing: it never compared the
     * whole day (S-24.6, S-24.7).
     */
    @Test
    void aRunThatCantFinishClearsNothing(CapturedOutput output) {
        LocalDate day = LocalDate.parse("2026-01-15");
        mismatchedDay(day);
        check(day, Look.FIRST);

        stripe.payments.put(
                fundedWithoutCharge, new ProviderStatement.Payment(true, paise(50_000)));
        stripe.refusing = true;
        try {
            assertThatThrownBy(() -> check(day, Look.SECOND))
                    .isInstanceOf(WorkflowFailedException.class);
        } finally {
            stripe.refusing = false;
        }

        assertThat(finding(day, FindingKind.CHARGE_MISSING).status()).isEqualTo(FindingStatus.OPEN);
        assertThat(
                        dsl.fetchCount(
                                RECONCILIATION_RUN,
                                RECONCILIATION_RUN.DAY.eq(day),
                                RECONCILIATION_RUN.FINISHED_AT.isNull()))
                .isEqualTo(1);
        assertThat(output.getAll()).contains("Reconciliation of " + day + " (SECOND look) gave up");
    }

    /** A failed run is tried again as a whole; a human is told once, by the last attempt. */
    @Test
    void onlyTheLastAttemptOfARunAlerts(CapturedOutput output) {
        LocalDate day = LocalDate.parse("2026-01-16");
        stripe.refusing = true;
        try {
            ReconciliationWorkflow workflow =
                    client.newWorkflowStub(
                            ReconciliationWorkflow.class,
                            WorkflowOptions.newBuilder()
                                    .setWorkflowId(ReconciliationWorkflow.idFor(day))
                                    .setTaskQueue(ReconciliationWorkflow.TASK_QUEUE)
                                    .setRetryOptions(ReconciliationWorkflowImpl.RUN_RETRY)
                                    .build());
            assertThatThrownBy(() -> workflow.check(day, Look.FIRST))
                    .isInstanceOf(WorkflowFailedException.class);
        } finally {
            stripe.refusing = false;
        }

        assertThat(output.getAll())
                .contains("Reconciliation of " + day + " (FIRST look) failed on attempt 1;")
                .contains("Reconciliation of " + day + " (FIRST look) failed on attempt 3;")
                .doesNotContain("failed on attempt 4")
                .containsOnlyOnce("Reconciliation of " + day + " (FIRST look) gave up");
    }

    /** An old Top-up that changed that day is checked with the day it changed. */
    @Test
    void aTopUpChangedThatDayIsChecked() {
        LocalDate day = LocalDate.parse("2026-01-17");
        TopUp old = topUp(TopUpState.FUNDED, fundedWithoutCharge, null, at(day.minusDays(9)));
        topUps.insertIfKeyIsNew(
                new TopUp(
                        old.id(),
                        old.customerId(),
                        old.idempotencyKey(),
                        old.amount(),
                        old.state(),
                        old.walletDeclineReason(),
                        old.paymentIntentId(),
                        old.refundId(),
                        old.createdAt(),
                        at(day)));

        check(day, Look.FIRST);

        assertThat(finding(day, FindingKind.CHARGE_MISSING).finding().reference())
                .isEqualTo(fundedWithoutCharge);
    }

    /** Both sides agree the card is charged, so only its age gives a stuck Top-up away. */
    @Test
    void aTopUpStuckAtPaidIsReported() {
        LocalDate day = LocalDate.parse("2026-01-18");
        topUps.insertIfKeyIsNew(topUp(TopUpState.PAID, agreeing, null, at(day)));
        stripe.payments.put(agreeing, new ProviderStatement.Payment(true, paise(50_000)));
        stripe.add(at(day), line(LineCategory.CHARGE, "ch_" + agreeing, agreeing, 50_000));

        assertThat(check(day, Look.FIRST).mismatches()).isEmpty();
        assertThat(check(day, Look.SECOND).mismatches())
                .singleElement()
                .asString()
                .startsWith("CHARGE_NOT_FUNDED " + agreeing);
    }

    /** Stripe: a charge nobody knows and one that agrees. Ours: a FUNDED with no charge. */
    private void mismatchedDay(LocalDate day) {
        topUps.insertIfKeyIsNew(topUp(TopUpState.FUNDED, fundedWithoutCharge, null, at(day)));
        topUps.insertIfKeyIsNew(topUp(TopUpState.FUNDED, agreeing, null, at(day)));
        stripe.payments.put(agreeing, new ProviderStatement.Payment(true, paise(50_000)));
        stripe.add(
                at(day), line(LineCategory.CHARGE, "ch_" + unknownCharge, unknownCharge, 50_000));
        stripe.add(at(day), line(LineCategory.CHARGE, "ch_" + agreeing, agreeing, 50_000));
    }

    private Summary check(LocalDate day, Look look) {
        return client.newWorkflowStub(
                        ReconciliationWorkflow.class,
                        WorkflowOptions.newBuilder()
                                .setWorkflowId(ReconciliationWorkflow.idFor(day))
                                .setTaskQueue(ReconciliationWorkflow.TASK_QUEUE)
                                .build())
                .check(day, look);
    }

    /** What a human reads: everything but the run that last saw it. */
    private List<String> report(LocalDate day) {
        return findings.findings(day).stream()
                .map(f -> f.finding() + " " + f.status() + " " + f.clearedAt())
                .toList();
    }

    private StoredFinding finding(LocalDate day, FindingKind kind) {
        return findings.findings(day).stream()
                .filter(f -> f.finding().kind() == kind)
                .findFirst()
                .orElseThrow();
    }

    /** Ten in the morning, India time. */
    private static Instant at(LocalDate day) {
        return day.atTime(LocalTime.of(10, 0)).atZone(INDIA).toInstant();
    }

    @TestConfiguration
    static class Fakes {

        @Bean
        @Primary
        FakeStatement fakeStatement() {
            return new FakeStatement();
        }
    }

    /** Stripe's side, in memory: lines by creation time, one per page. */
    static class FakeStatement implements ProviderStatement {

        private record Dated(Instant created, Line line) {}

        private final List<Dated> lines = new CopyOnWriteArrayList<>();
        final Map<String, Payment> payments = new ConcurrentHashMap<>();
        volatile boolean refusing;

        void add(Instant created, Line line) {
            lines.add(new Dated(created, line));
        }

        @Override
        public Page page(Instant from, Instant to, @Nullable String after) {
            refuseIfAsked();
            List<Line> day = new ArrayList<>();
            for (Dated dated : lines) {
                if (!dated.created().isBefore(from) && dated.created().isBefore(to)) {
                    day.add(dated.line());
                }
            }
            int next = 0;
            if (after != null) {
                for (int i = 0; i < day.size(); i++) {
                    if (day.get(i).id().equals(after)) {
                        next = i + 1;
                    }
                }
            }
            if (next >= day.size()) {
                return new Page(List.of(), null);
            }
            Line line = day.get(next);
            return new Page(List.of(line), next + 1 < day.size() ? line.id() : null);
        }

        @Override
        public Optional<Payment> payment(String paymentIntentId) {
            refuseIfAsked();
            return Optional.ofNullable(payments.get(paymentIntentId));
        }

        @Override
        public Optional<Refund> refund(String refundId) {
            refuseIfAsked();
            return Optional.empty();
        }

        @Override
        public Optional<Dispute> dispute(String disputeId) {
            refuseIfAsked();
            return Optional.empty();
        }

        private void refuseIfAsked() {
            if (refusing) {
                throw new RejectedException("Stripe refused the key", null);
            }
        }
    }
}
