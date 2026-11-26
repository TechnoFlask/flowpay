package io.github.technoflask.flowpay.reporting.flow.persistence;

import static io.github.technoflask.flowpay.reporting.jooq.Tables.FUNDING_FACT;
import static io.github.technoflask.flowpay.reporting.jooq.Tables.TRANSFER_FACT;

import io.github.technoflask.flowpay.reporting.flow.domain.FlowFact;
import io.github.technoflask.flowpay.reporting.jooq.Keys;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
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
}
