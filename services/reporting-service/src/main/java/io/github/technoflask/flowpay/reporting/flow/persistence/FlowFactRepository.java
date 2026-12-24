package io.github.technoflask.flowpay.reporting.flow.persistence;

import static io.github.technoflask.flowpay.reporting.jooq.Tables.FLOW_FACT;

import io.github.technoflask.flowpay.reporting.flow.domain.Flow;
import io.github.technoflask.flowpay.reporting.flow.domain.FlowFact;
import io.github.technoflask.flowpay.reporting.jooq.Keys;
import io.github.technoflask.flowpay.reporting.shared.CurrencyTotal;
import io.github.technoflask.flowpay.reporting.shared.Days;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;
import org.jooq.impl.SQLDataType;
import org.springframework.stereotype.Repository;

/**
 * The {@code flow_fact} table: every flow's facts, each row tagged with its flow's code. Constraint
 * categories (ADR-0007) are registered in {@code docs/schema.md}: {@code pk_flow_fact} is Expected
 * and never raised, since {@link #insert} conflicts on it by name and does nothing; the {@code
 * ck_flow_fact_*} checks are Invariant breaches, left to raise.
 */
@Repository
@RequiredArgsConstructor
public class FlowFactRepository {

    private final DSLContext dsl;

    /**
     * Adds the fact, unless its event is already there.
     *
     * @return {@code false} if the event was already recorded
     */
    public boolean insert(FlowFact fact) {
        return dsl.insertInto(FLOW_FACT)
                        .set(FLOW_FACT.EVENT_ID, fact.eventId())
                        .set(FLOW_FACT.FLOW, code(fact.flow()))
                        .set(FLOW_FACT.SLOT, fact.slot().start().atOffset(ZoneOffset.UTC))
                        .set(FLOW_FACT.AMOUNT, fact.amount())
                        .set(FLOW_FACT.CURRENCY, fact.currency())
                        // Named, so no other constraint's violation is swallowed.
                        .onConflictOnConstraint(Keys.PK_FLOW_FACT)
                        .doNothing()
                        .execute()
                == 1;
    }

    /**
     * The flow's facts from {@code from} up to {@code until}, summed per India day and currency.
     * The day is the slot's, found here since it is never stored (V2__flow_facts.sql). A day or
     * currency with no facts has no entry.
     *
     * @return per day in order, its totals in currency order
     */
    public Map<LocalDate, List<CurrencyTotal>> totalsPerDay(
            Flow flow, Instant from, Instant until) {
        // The zone is inlined, not bound: two bound parameters would make the SELECT's and the
        // GROUP BY's day two different expressions to Postgres.
        Field<LocalDate> day =
                DSL.field(
                        "({0} AT TIME ZONE {1})::date",
                        SQLDataType.LOCALDATE, FLOW_FACT.SLOT, DSL.inline(Days.ZONE.getId()));
        Field<BigDecimal> sum = DSL.sum(FLOW_FACT.AMOUNT);
        Field<Long> count = DSL.count().coerce(Long.class);
        return dsl.select(day, FLOW_FACT.CURRENCY, sum, count)
                .from(FLOW_FACT)
                // On flow and the raw slot, so ix_flow_fact_flow_slot reads only the range's rows.
                .where(FLOW_FACT.FLOW.eq(code(flow)))
                .and(FLOW_FACT.SLOT.ge(from.atOffset(ZoneOffset.UTC)))
                .and(FLOW_FACT.SLOT.lt(until.atOffset(ZoneOffset.UTC)))
                .groupBy(day, FLOW_FACT.CURRENCY)
                .orderBy(day, FLOW_FACT.CURRENCY)
                .fetchGroups(
                        row -> row.get(day),
                        row ->
                                new CurrencyTotal(
                                        row.get(FLOW_FACT.CURRENCY), row.get(sum), row.get(count)));
    }

    /**
     * The code {@code flow_fact.flow} stores for a flow, written here by hand and never its {@link
     * Flow#ordinal()}: adding or reordering a flow must not change what a stored row means. A flow
     * added to the enum doesn't compile until it has one, and {@code ck_flow_fact_flow} lists them
     * all. Nothing reads a flow back from a row, so there is no decoding.
     */
    static short code(Flow flow) {
        return switch (flow) {
            case FUNDING -> 1;
            case TRANSFER -> 2;
        };
    }
}
