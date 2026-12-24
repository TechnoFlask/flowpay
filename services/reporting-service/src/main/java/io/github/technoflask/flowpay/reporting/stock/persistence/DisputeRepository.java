package io.github.technoflask.flowpay.reporting.stock.persistence;

import static io.github.technoflask.flowpay.reporting.jooq.Tables.DISPUTE;
import static org.jooq.impl.DSL.excluded;

import io.github.technoflask.flowpay.reporting.jooq.Keys;
import io.github.technoflask.flowpay.reporting.shared.CurrencyTotal;
import io.github.technoflask.flowpay.reporting.stock.domain.Dispute;
import io.github.technoflask.flowpay.reporting.stock.domain.DisputeStatus;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/**
 * The {@code dispute} table: one row per dispute, its status stored as {@link
 * DisputeStatus#getRank()}. Its {@code pk_dispute} is Expected and never raised (ADR-0007, {@code
 * docs/schema.md}): {@link #moveForward} conflicts on it by name.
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
    public boolean moveForward(Dispute dispute) {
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

    /**
     * The disputed amounts summed per status and currency. A status or currency with no dispute has
     * no entry.
     *
     * @return per status, in {@link DisputeStatus}'s order, its totals in currency order
     */
    public Map<DisputeStatus, List<CurrencyTotal>> totalsPerStatus() {
        Field<BigDecimal> sum = DSL.sum(DISPUTE.AMOUNT);
        Field<Long> count = DSL.count().coerce(Long.class);
        // Built empty, then filled: new EnumMap<>(map) refuses an empty map that isn't one.
        Map<DisputeStatus, List<CurrencyTotal>> totals = new EnumMap<>(DisputeStatus.class);
        totals.putAll(
                dsl.select(DISPUTE.STATUS, DISPUTE.CURRENCY, sum, count)
                        .from(DISPUTE)
                        .groupBy(DISPUTE.STATUS, DISPUTE.CURRENCY)
                        .orderBy(DISPUTE.CURRENCY)
                        .fetchGroups(
                                row -> statusOf(row.get(DISPUTE.STATUS)),
                                row ->
                                        new CurrencyTotal(
                                                row.get(DISPUTE.CURRENCY),
                                                row.get(sum),
                                                row.get(count))));
        return totals;
    }

    /**
     * The status a stored rank stands for, found by {@link DisputeStatus#getRank()}, so the ranks
     * live in one place.
     *
     * @throws IllegalArgumentException if no status has that rank
     */
    static DisputeStatus statusOf(int rank) {
        return Arrays.stream(DisputeStatus.values())
                .filter(status -> status.getRank() == rank)
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("No dispute status ranks " + rank));
    }
}
