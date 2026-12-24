package io.github.technoflask.flowpay.payment.reconciliation.persistence;

import static io.github.technoflask.flowpay.payment.jooq.tables.ReconciliationFee.RECONCILIATION_FEE;
import static io.github.technoflask.flowpay.payment.jooq.tables.ReconciliationFinding.RECONCILIATION_FINDING;
import static io.github.technoflask.flowpay.payment.jooq.tables.ReconciliationRun.RECONCILIATION_RUN;

import io.github.technoflask.flowpay.payment.reconciliation.domain.Finding;
import io.github.technoflask.flowpay.payment.reconciliation.domain.FindingStatus;
import io.github.technoflask.flowpay.payment.reconciliation.domain.Look;
import io.github.technoflask.flowpay.payment.reconciliation.domain.StoredFinding;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/**
 * Reads and writes the reconciliation's tables. Every write is safe to repeat: a retried activity
 * or a re-run of a day changes nothing it already wrote.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ReconciliationRepository {

    private final DSLContext dsl;

    /** Records a run of {@code day} as started; a retried insert of the same id writes nothing. */
    public void insertRun(UUID id, LocalDate day, Look look, Instant startedAt) {
        dsl.insertInto(RECONCILIATION_RUN)
                .set(RECONCILIATION_RUN.ID, id)
                .set(RECONCILIATION_RUN.DAY, day)
                .set(RECONCILIATION_RUN.LOOK, look)
                .set(RECONCILIATION_RUN.STARTED_AT, Timestamps.stored(startedAt))
                .onConflictDoNothing()
                .execute();
    }

    /**
     * Writes a finding of {@code day} as seen by {@code runId}. New → OPEN. Already there → what it
     * says is refreshed and the run noted; a CLEARED one found again is OPEN again; a RESOLVED one
     * stays RESOLVED (a human's word).
     */
    public void saveFinding(LocalDate day, Finding finding, UUID runId, Instant now) {
        Instant at = Timestamps.stored(now);
        var cleared = RECONCILIATION_FINDING.STATUS.eq(FindingStatus.CLEARED);
        dsl.insertInto(RECONCILIATION_FINDING)
                .set(RECONCILIATION_FINDING.DAY, day)
                .set(RECONCILIATION_FINDING.REFERENCE, finding.reference())
                .set(RECONCILIATION_FINDING.KIND, finding.kind())
                .set(RECONCILIATION_FINDING.IN_FLIGHT, finding.inFlight())
                .set(RECONCILIATION_FINDING.DETAIL, finding.detail())
                .set(RECONCILIATION_FINDING.STATUS, FindingStatus.OPEN)
                .set(RECONCILIATION_FINDING.FOUND_AT, at)
                .set(RECONCILIATION_FINDING.LAST_RUN_ID, runId)
                .set(RECONCILIATION_FINDING.UPDATED_AT, at)
                .onConflict(
                        RECONCILIATION_FINDING.DAY,
                        RECONCILIATION_FINDING.REFERENCE,
                        RECONCILIATION_FINDING.KIND)
                .doUpdate()
                .set(RECONCILIATION_FINDING.IN_FLIGHT, finding.inFlight())
                .set(RECONCILIATION_FINDING.DETAIL, finding.detail())
                .set(RECONCILIATION_FINDING.LAST_RUN_ID, runId)
                .set(
                        RECONCILIATION_FINDING.STATUS,
                        DSL.when(
                                        cleared,
                                        DSL.val(FindingStatus.OPEN, RECONCILIATION_FINDING.STATUS))
                                .otherwise(RECONCILIATION_FINDING.STATUS))
                .set(
                        RECONCILIATION_FINDING.CLEARED_AT,
                        DSL.when(cleared, DSL.castNull(RECONCILIATION_FINDING.CLEARED_AT))
                                .otherwise(RECONCILIATION_FINDING.CLEARED_AT))
                .set(RECONCILIATION_FINDING.UPDATED_AT, at)
                .execute();
    }

    /**
     * Marks CLEARED the OPEN findings of {@code day} that {@code runId} didn't see. Only for a run
     * that compared the whole day.
     *
     * @return how many were cleared
     */
    public int clearUnseen(LocalDate day, UUID runId, Instant now) {
        Instant at = Timestamps.stored(now);
        return dsl.update(RECONCILIATION_FINDING)
                .set(RECONCILIATION_FINDING.STATUS, FindingStatus.CLEARED)
                .set(RECONCILIATION_FINDING.CLEARED_AT, at)
                .set(RECONCILIATION_FINDING.UPDATED_AT, at)
                .where(RECONCILIATION_FINDING.DAY.eq(day))
                .and(RECONCILIATION_FINDING.STATUS.eq(FindingStatus.OPEN))
                .and(RECONCILIATION_FINDING.LAST_RUN_ID.ne(runId))
                .execute();
    }

    /** The day's OPEN findings, mismatches first, then by reference. */
    public List<StoredFinding> openFindings(LocalDate day) {
        return dsl.selectFrom(RECONCILIATION_FINDING)
                .where(RECONCILIATION_FINDING.DAY.eq(day))
                .and(RECONCILIATION_FINDING.STATUS.eq(FindingStatus.OPEN))
                .orderBy(
                        RECONCILIATION_FINDING.IN_FLIGHT,
                        RECONCILIATION_FINDING.REFERENCE,
                        RECONCILIATION_FINDING.KIND)
                .fetch(ReconciliationRepository::finding);
    }

    /** Every finding of {@code day}, whatever its status. */
    public List<StoredFinding> findings(LocalDate day) {
        return dsl.selectFrom(RECONCILIATION_FINDING)
                .where(RECONCILIATION_FINDING.DAY.eq(day))
                .orderBy(RECONCILIATION_FINDING.REFERENCE, RECONCILIATION_FINDING.KIND)
                .fetch(ReconciliationRepository::finding);
    }

    /** Stripe's fee total for a run, in one balance currency; written once. */
    public void insertFee(UUID runId, String currency, long amountMinor) {
        dsl.insertInto(RECONCILIATION_FEE)
                .set(RECONCILIATION_FEE.RUN_ID, runId)
                .set(RECONCILIATION_FEE.CURRENCY, currency)
                .set(RECONCILIATION_FEE.AMOUNT_MINOR, amountMinor)
                .onConflictDoNothing()
                .execute();
    }

    /**
     * Records the run as finished with its counts, guarded by {@code finished_at IS NULL}.
     *
     * @return false if it was finished already (a retried activity): nothing written
     */
    public boolean finishRun(
            UUID id, Instant finishedAt, int stripeLines, int recordsChecked, int openFindings) {
        return dsl.update(RECONCILIATION_RUN)
                        .set(RECONCILIATION_RUN.FINISHED_AT, Timestamps.stored(finishedAt))
                        .set(RECONCILIATION_RUN.STRIPE_LINES, stripeLines)
                        .set(RECONCILIATION_RUN.RECORDS_CHECKED, recordsChecked)
                        .set(RECONCILIATION_RUN.OPEN_FINDINGS, openFindings)
                        .where(RECONCILIATION_RUN.ID.eq(id))
                        .and(RECONCILIATION_RUN.FINISHED_AT.isNull())
                        .execute()
                == 1;
    }

    /** The newest day a run finished comparing: the dead man's switch's fact. */
    public Optional<LocalDate> newestFinishedDay() {
        // MAX over no rows is one row holding null.
        return Optional.ofNullable(
                dsl.select(DSL.max(RECONCILIATION_RUN.DAY))
                        .from(RECONCILIATION_RUN)
                        .where(RECONCILIATION_RUN.FINISHED_AT.isNotNull())
                        .fetchOne(0, LocalDate.class));
    }

    private static StoredFinding finding(Record row) {
        return new StoredFinding(
                row.get(RECONCILIATION_FINDING.DAY),
                new Finding(
                        row.get(RECONCILIATION_FINDING.REFERENCE),
                        row.get(RECONCILIATION_FINDING.KIND),
                        row.get(RECONCILIATION_FINDING.IN_FLIGHT),
                        row.get(RECONCILIATION_FINDING.DETAIL)),
                row.get(RECONCILIATION_FINDING.STATUS),
                row.get(RECONCILIATION_FINDING.LAST_RUN_ID),
                row.get(RECONCILIATION_FINDING.CLEARED_AT));
    }
}
