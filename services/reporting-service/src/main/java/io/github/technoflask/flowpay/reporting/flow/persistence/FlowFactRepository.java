package io.github.technoflask.flowpay.reporting.flow.persistence;

import static io.github.technoflask.flowpay.reporting.jooq.Tables.FUNDING_FACT;
import static io.github.technoflask.flowpay.reporting.jooq.Tables.TRANSFER_FACT;

import io.github.technoflask.flowpay.reporting.CurrencyTotal;
import io.github.technoflask.flowpay.reporting.flow.domain.Flow;
import io.github.technoflask.flowpay.reporting.flow.domain.FlowFact;
import io.github.technoflask.flowpay.reporting.flow.domain.Slot;
import io.github.technoflask.flowpay.reporting.jooq.Keys;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.jooq.impl.SQLDataType;
import org.springframework.stereotype.Repository;

/**
 * The {@code funding_fact} and {@code transfer_fact} tables. Constraint categories (ADR-0007) are
 * registered in {@code docs/schema.md}: each {@code pk_*_fact} is Expected and never raised, since
 * {@link #insert} conflicts on it by name and does nothing; the {@code ck_*} checks are Invariant
 * breaches, left to raise.
 */
@Repository
@RequiredArgsConstructor
public class FlowFactRepository {

    private final DSLContext dsl;

    /**
     * Adds the fact to its flow's table, unless its event is already there.
     *
     * @return {@code false} if the event was already recorded
     */
    public boolean insert(FlowFact fact) {
        OffsetDateTime slot = fact.slot().start().atOffset(ZoneOffset.UTC);
        int inserted =
                switch (fact.flow()) {
                    case FUNDING ->
                            dsl.insertInto(FUNDING_FACT)
                                    .set(FUNDING_FACT.EVENT_ID, fact.eventId())
                                    .set(FUNDING_FACT.SLOT, slot)
                                    .set(FUNDING_FACT.AMOUNT, fact.amount())
                                    .set(FUNDING_FACT.CURRENCY, fact.currency())
                                    // Named, so no other constraint's violation is swallowed.
                                    .onConflictOnConstraint(Keys.PK_FUNDING_FACT)
                                    .doNothing()
                                    .execute();
                    case TRANSFER ->
                            dsl.insertInto(TRANSFER_FACT)
                                    .set(TRANSFER_FACT.EVENT_ID, fact.eventId())
                                    .set(TRANSFER_FACT.SLOT, slot)
                                    .set(TRANSFER_FACT.AMOUNT, fact.amount())
                                    .set(TRANSFER_FACT.CURRENCY, fact.currency())
                                    .onConflictOnConstraint(Keys.PK_TRANSFER_FACT)
                                    .doNothing()
                                    .execute();
                };
        return inserted == 1;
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
        return switch (flow) {
            case FUNDING ->
                    totalsPerDay(
                            FUNDING_FACT,
                            FUNDING_FACT.SLOT,
                            FUNDING_FACT.AMOUNT,
                            FUNDING_FACT.CURRENCY,
                            from,
                            until);
            case TRANSFER ->
                    totalsPerDay(
                            TRANSFER_FACT,
                            TRANSFER_FACT.SLOT,
                            TRANSFER_FACT.AMOUNT,
                            TRANSFER_FACT.CURRENCY,
                            from,
                            until);
        };
    }

    /** Both fact tables have the same columns; only which table differs. */
    private Map<LocalDate, List<CurrencyTotal>> totalsPerDay(
            Table<?> table,
            Field<OffsetDateTime> slot,
            Field<BigDecimal> amount,
            Field<String> currency,
            Instant from,
            Instant until) {
        Field<LocalDate> day =
                DSL.field(
                        "({0} AT TIME ZONE {1})::date",
                        SQLDataType.LOCALDATE, slot, DSL.inline(Slot.DAY_ZONE.getId()));
        Field<BigDecimal> sum = DSL.sum(amount);
        Field<Integer> count = DSL.count();
        return dsl.select(day, currency, sum, count)
                .from(table)
                // On slot, so ix_*_fact_slot reads only the range's rows.
                .where(slot.ge(from.atOffset(ZoneOffset.UTC)))
                .and(slot.lt(until.atOffset(ZoneOffset.UTC)))
                .groupBy(day, currency)
                .orderBy(day, currency)
                .fetchGroups(
                        row -> row.get(day),
                        row -> new CurrencyTotal(row.get(currency), row.get(sum), row.get(count)));
    }
}
