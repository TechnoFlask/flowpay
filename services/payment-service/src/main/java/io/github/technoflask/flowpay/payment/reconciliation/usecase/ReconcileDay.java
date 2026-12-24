package io.github.technoflask.flowpay.payment.reconciliation.usecase;

import io.github.technoflask.flowpay.payment.dispute.domain.Dispute;
import io.github.technoflask.flowpay.payment.reconciliation.ReconciliationProperties;
import io.github.technoflask.flowpay.payment.reconciliation.domain.DayWindow;
import io.github.technoflask.flowpay.payment.reconciliation.domain.DisputeRecords;
import io.github.technoflask.flowpay.payment.reconciliation.domain.Finding;
import io.github.technoflask.flowpay.payment.reconciliation.domain.Look;
import io.github.technoflask.flowpay.payment.reconciliation.domain.ProviderStatement;
import io.github.technoflask.flowpay.payment.reconciliation.domain.ProviderStatement.Line;
import io.github.technoflask.flowpay.payment.reconciliation.domain.RecordCheck;
import io.github.technoflask.flowpay.payment.reconciliation.domain.StatementLineCheck;
import io.github.technoflask.flowpay.payment.reconciliation.domain.StoredFinding;
import io.github.technoflask.flowpay.payment.reconciliation.domain.TopUpRecords;
import io.github.technoflask.flowpay.payment.reconciliation.persistence.ReconciliationRepository;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.platform.ids.UuidV7;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * One run of one day (S-24), in steps the workflow calls as activities, so a failure retries one
 * page, not the day (S-24.7). Every step is safe to repeat: findings are keyed (S-24.6), and a
 * repeated page writes the same rows again.
 *
 * <ol>
 *   <li>{@link #start}: a run record.
 *   <li>{@link #statementPage}, until no cursor: Stripe → us, each line against the record that
 *       owns it, by id (S-24.3).
 *   <li>{@link #topUps} and {@link #disputes}, until no cursor: us → Stripe, each record of the day
 *       looked up at Stripe by id (S-24.4).
 *   <li>{@link #finish}: clear what this run didn't see, record the fees and counts. Only after
 *       every page, so a crashed run clears nothing (S-24.6).
 * </ol>
 */
@Service
@RequiredArgsConstructor
public class ReconcileDay {

    /**
     * Our records per page: each may cost two Stripe calls. Small enough that a page fits one
     * attempt of its activity even when every call is as slow as Stripe's timeout allows.
     */
    static final int RECORDS_PAGE = 10;

    private final ProviderStatement statement;
    private final TopUpRecords topUps;
    private final DisputeRecords disputes;
    private final ReconciliationRepository runs;
    private final ReconciliationProperties properties;
    private final Clock clock;

    /** Records a run of {@code day}; its id ties the findings it sees to it. */
    public UUID start(LocalDate day, Look look) {
        UUID id = UuidV7.generate();
        runs.insertRun(id, day, look, Timestamps.now(clock));
        return id;
    }

    /**
     * One page of Stripe's statement for the day.
     *
     * @param after the previous page's cursor; null for the first
     */
    public StatementPage statementPage(
            UUID runId, LocalDate day, Look look, @Nullable String after) {
        DayWindow window = window(day);
        ProviderStatement.Page page = statement.page(window.from(), window.to(), after);
        int found = 0;
        Map<String, Long> fees = new TreeMap<>();
        for (Line line : page.lines()) {
            Optional<Finding> finding = check(line, look);
            if (finding.isPresent()) {
                runs.saveFinding(day, finding.get(), runId, Timestamps.now(clock));
                found++;
            }
            fees.merge(line.fee().currency(), line.fee().minorUnits(), Long::sum);
        }
        return new StatementPage(page.lines().size(), found, fees, page.next());
    }

    /**
     * One page of the Top-ups created or changed that day, each against Stripe.
     *
     * @param after the last Top-up id of the previous page; null for the first
     */
    public RecordsPage topUps(UUID runId, LocalDate day, Look look, @Nullable String after) {
        DayWindow window = window(day);
        List<TopUp> page =
                topUps.createdOrChangedBetween(
                        window.from(),
                        window.to(),
                        after == null ? null : UUID.fromString(after),
                        RECORDS_PAGE);
        int found = 0;
        for (TopUp topUp : page) {
            for (Finding finding : check(topUp, look)) {
                runs.saveFinding(day, finding, runId, Timestamps.now(clock));
                found++;
            }
        }
        return new RecordsPage(
                page.size(),
                found,
                page.size() < RECORDS_PAGE ? null : page.getLast().id().toString());
    }

    /**
     * One page of the Disputes opened or changed that day, each against Stripe.
     *
     * @param after the last dispute id of the previous page; null for the first
     */
    public RecordsPage disputes(UUID runId, LocalDate day, Look look, @Nullable String after) {
        DayWindow window = window(day);
        List<Dispute> page =
                disputes.openedOrChangedBetween(window.from(), window.to(), after, RECORDS_PAGE);
        int found = 0;
        for (Dispute dispute : page) {
            Optional<Finding> finding =
                    RecordCheck.dispute(
                            dispute, statement.dispute(dispute.id()).orElse(null), look);
            if (finding.isPresent()) {
                runs.saveFinding(day, finding.get(), runId, Timestamps.now(clock));
                found++;
            }
        }
        return new RecordsPage(
                page.size(), found, page.size() < RECORDS_PAGE ? null : page.getLast().id());
    }

    /**
     * Ends a run that compared the whole day: clears the day's OPEN findings it didn't see, records
     * the fees and counts. One transaction, so a crash leaves the run unfinished and nothing
     * cleared. Repeated (a retried activity), it clears nothing new and rewrites nothing.
     *
     * @param fees Stripe's fees on the lines read, per balance currency, in minor units
     */
    @Transactional
    public Summary finish(
            UUID runId,
            LocalDate day,
            int stripeLines,
            int recordsChecked,
            Map<String, Long> fees) {
        int cleared = runs.clearUnseen(day, runId, Timestamps.now(clock));
        List<StoredFinding> open = runs.openFindings(day);
        fees.forEach((currency, minor) -> runs.insertFee(runId, currency, minor));
        runs.finishRun(runId, Timestamps.now(clock), stripeLines, recordsChecked, open.size());
        List<String> mismatches = new ArrayList<>();
        int inFlight = 0;
        for (StoredFinding stored : open) {
            Finding finding = stored.finding();
            if (finding.inFlight()) {
                inFlight++;
            } else {
                mismatches.add(
                        finding.kind() + " " + finding.reference() + ": " + finding.detail());
            }
        }
        return new Summary(mismatches, inFlight, cleared);
    }

    private Optional<Finding> check(Line line, Look look) {
        return switch (line.category()) {
            case CHARGE, REFUND, REFUND_FAILURE -> {
                String paymentIntentId = line.paymentIntentId();
                @Nullable TopUp topUp =
                        paymentIntentId == null
                                ? null
                                : topUps.byPaymentIntent(paymentIntentId).orElse(null);
                yield StatementLineCheck.ofTopUp(line, topUp, look);
            }
            case DISPUTE, DISPUTE_REVERSAL ->
                    StatementLineCheck.ofDispute(
                            line, disputes.byId(line.objectId()).orElse(null), look);
        };
    }

    private List<Finding> check(TopUp topUp, Look look) {
        List<Finding> found = new ArrayList<>();
        RecordCheck.funding(topUp, look).ifPresent(found::add);
        String paymentIntentId = RecordCheck.paymentToAsk(topUp);
        if (paymentIntentId != null) {
            RecordCheck.payment(topUp, statement.payment(paymentIntentId).orElse(null))
                    .ifPresent(found::add);
        }
        String refundId = RecordCheck.refundToAsk(topUp);
        if (refundId != null) {
            RecordCheck.refund(topUp, statement.refund(refundId).orElse(null), look)
                    .ifPresent(found::add);
        }
        return found;
    }

    private DayWindow window(LocalDate day) {
        return DayWindow.of(day, properties.zone());
    }

    /**
     * @param fees Stripe's fees on the page's lines, per balance currency, in minor units
     * @param next the cursor for the next page; null when the statement is done
     */
    public record StatementPage(
            int lines, int findings, Map<String, Long> fees, @Nullable String next) {}

    /**
     * @param next the cursor for the next page; null when the records are done
     */
    public record RecordsPage(int checked, int findings, @Nullable String next) {}

    /**
     * What a finished run left open for its day.
     *
     * @param mismatches each open mismatch, for the alert
     * @param inFlight how many open findings are only in flight
     * @param cleared how many this run cleared
     */
    public record Summary(List<String> mismatches, int inFlight, int cleared) {

        public Summary {
            mismatches = List.copyOf(mismatches);
        }
    }
}
