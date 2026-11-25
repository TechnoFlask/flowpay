package io.github.technoflask.flowpay.payment.reconciliation.persistence;

import static io.github.technoflask.flowpay.payment.jooq.tables.ReconciliationFee.RECONCILIATION_FEE;
import static io.github.technoflask.flowpay.payment.jooq.tables.ReconciliationFinding.RECONCILIATION_FINDING;
import static io.github.technoflask.flowpay.payment.jooq.tables.ReconciliationRun.RECONCILIATION_RUN;

import io.github.technoflask.flowpay.payment.reconciliation.domain.Finding;
import io.github.technoflask.flowpay.payment.reconciliation.domain.FindingKind;
import io.github.technoflask.flowpay.payment.reconciliation.domain.FindingStatus;
import io.github.technoflask.flowpay.payment.reconciliation.domain.Look;
import io.github.technoflask.flowpay.payment.reconciliation.domain.StoredFinding;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.impl.DSL;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;

/**
 * Reads and writes the reconciliation's tables (S-24.6). Every write is safe to repeat: a retried
 * activity or a re-run of a day changes nothing it already wrote.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ReconciliationRepository {

    private static final String OPEN = FindingStatus.OPEN.name();
    private static final String CLEARED = FindingStatus.CLEARED.name();

    private final DSLContext dsl;

    /** Records a run of {@code day} as started; a retried insert of the same id writes nothing. */
    public void insertRun(UUID id, LocalDate day, Look look, Instant startedAt) {
        dsl.insertInto(RECONCILIATION_RUN)
                .set(RECONCILIATION_RUN.ID, id)
                .set(RECONCILIATION_RUN.DAY, day)
                .set(RECONCILIATION_RUN.LOOK, look.name())
                .set(RECONCILIATION_RUN.STARTED_AT, Timestamps.toColumn(startedAt))
                .onConflictDoNothing()
                .execute();
    }

    /**
     * Writes a finding of {@code day} as seen by {@code runId}. New → OPEN. Already there → what it
     * says is refreshed and the run noted; a CLEARED one found again is OPEN again; a RESOLVED one
     * stays RESOLVED (a human's word, S-24.6).
     */
    public void saveFinding(LocalDate day, Finding finding, UUID runId, Instant now) {
        OffsetDateTime at = Timestamps.toColumn(now);
        dsl.insertInto(RECONCILIATION_FINDING)
                .set(RECONCILIATION_FINDING.DAY, day)
                .set(RECONCILIATION_FINDING.REFERENCE, finding.reference())
                .set(RECONCILIATION_FINDING.KIND, finding.kind().name())
                .set(RECONCILIATION_FINDING.IN_FLIGHT, finding.inFlight())
                .set(RECONCILIATION_FINDING.DETAIL, finding.detail())
                .set(RECONCILIATION_FINDING.STATUS, OPEN)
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
                        DSL.when(RECONCILIATION_FINDING.STATUS.eq(CLEARED), DSL.inline(OPEN))
                                .otherwise(RECONCILIATION_FINDING.STATUS))
                .set(
                        RECONCILIATION_FINDING.CLEARED_AT,
                        DSL.when(
                                        RECONCILIATION_FINDING.STATUS.eq(CLEARED),
                                        DSL.castNull(RECONCILIATION_FINDING.CLEARED_AT))
                                .otherwise(RECONCILIATION_FINDING.CLEARED_AT))
                .set(RECONCILIATION_FINDING.UPDATED_AT, at)
                .execute();
    }

    /**
     * Marks CLEARED the OPEN findings of {@code day} that {@code runId} didn't see. Only for a run
     * that compared the whole day (S-24.6).
     *
     * @return how many were cleared
     */
    public int clearUnseen(LocalDate day, UUID runId, Instant now) {
        OffsetDateTime at = Timestamps.toColumn(now);
        return dsl.update(RECONCILIATION_FINDING)
                .set(RECONCILIATION_FINDING.STATUS, CLEARED)
                .set(RECONCILIATION_FINDING.CLEARED_AT, at)
                .set(RECONCILIATION_FINDING.UPDATED_AT, at)
                .where(RECONCILIATION_FINDING.DAY.eq(day))
                .and(RECONCILIATION_FINDING.STATUS.eq(OPEN))
                .and(RECONCILIATION_FINDING.LAST_RUN_ID.ne(runId))
                .execute();
    }

    /** The day's OPEN findings, mismatches first, then by reference. */
    public List<StoredFinding> openFindings(LocalDate day) {
        return dsl.selectFrom(RECONCILIATION_FINDING)
                .where(RECONCILIATION_FINDING.DAY.eq(day))
                .and(RECONCILIATION_FINDING.STATUS.eq(OPEN))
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
                        .set(RECONCILIATION_RUN.FINISHED_AT, Timestamps.toColumn(finishedAt))
                        .set(RECONCILIATION_RUN.STRIPE_LINES, stripeLines)
                        .set(RECONCILIATION_RUN.RECORDS_CHECKED, recordsChecked)
                        .set(RECONCILIATION_RUN.OPEN_FINDINGS, openFindings)
                        .where(RECONCILIATION_RUN.ID.eq(id))
                        .and(RECONCILIATION_RUN.FINISHED_AT.isNull())
                        .execute()
                == 1;
    }

    /** The newest day a run finished comparing: the dead man's switch's fact (S-24.7). */
    public Optional<LocalDate> newestFinishedDay() {
        // MAX over no rows is one row holding null.
        return Optional.ofNullable(
                dsl.select(DSL.max(RECONCILIATION_RUN.DAY))
                        .from(RECONCILIATION_RUN)
                        .where(RECONCILIATION_RUN.FINISHED_AT.isNotNull())
                        .fetchOne(0, LocalDate.class));
    }

    private static StoredFinding finding(Record row) {
        @Nullable OffsetDateTime cleared = row.get(RECONCILIATION_FINDING.CLEARED_AT);
        return new StoredFinding(
                row.get(RECONCILIATION_FINDING.DAY),
                new Finding(
                        row.get(RECONCILIATION_FINDING.REFERENCE),
                        FindingKind.valueOf(row.get(RECONCILIATION_FINDING.KIND)),
                        row.get(RECONCILIATION_FINDING.IN_FLIGHT),
                        row.get(RECONCILIATION_FINDING.DETAIL)),
                FindingStatus.valueOf(row.get(RECONCILIATION_FINDING.STATUS)),
                row.get(RECONCILIATION_FINDING.LAST_RUN_ID),
                cleared == null ? null : cleared.toInstant());
    }
}
