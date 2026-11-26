package io.github.technoflask.flowpay.reporting.stock.persistence;

import static io.github.technoflask.flowpay.reporting.jooq.Tables.DISPUTE;
import static org.jooq.impl.DSL.excluded;

import io.github.technoflask.flowpay.reporting.jooq.Keys;
import io.github.technoflask.flowpay.reporting.stock.domain.DisputeStock;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/**
 * The {@code dispute} table: one row per dispute, its status stored as {@code DisputeStatus}'s
 * rank. Its {@code pk_dispute} is Expected and never raised (ADR-0007, {@code docs/schema.md}):
 * {@link #moveForward} conflicts on it by name.
 */
@Repository
@RequiredArgsConstructor
public class DisputeRepository {

    private final DSLContext dsl;

    /**
     * Records the dispute at its status, or moves an existing row up to it. The comparison is in
     * the statement itself, under the row's lock, so two events for one dispute racing each other
     * still leave the higher status: a read in Java and a write after it would let the lower one
     * win. Only the status moves; the amount is the one first recorded.
     *
     * @return {@code false} if the row was already at that status or past it
     */
    public boolean moveForward(DisputeStock dispute) {
        return dsl.insertInto(DISPUTE)
                        .set(DISPUTE.DISPUTE_ID, dispute.disputeId())
                        .set(DISPUTE.STATUS, (short) dispute.status().getRank())
                        .set(DISPUTE.AMOUNT, dispute.amount())
                        .set(DISPUTE.CURRENCY, dispute.currency())
                        .onConflictOnConstraint(Keys.PK_DISPUTE)
                        .doUpdate()
                        .set(DISPUTE.STATUS, excluded(DISPUTE.STATUS))
                        .where(DISPUTE.STATUS.lt(excluded(DISPUTE.STATUS)))
                        .execute()
                == 1;
    }
}
