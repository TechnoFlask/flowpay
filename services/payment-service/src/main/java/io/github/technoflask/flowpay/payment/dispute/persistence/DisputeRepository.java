package io.github.technoflask.flowpay.payment.dispute.persistence;

import static io.github.technoflask.flowpay.payment.jooq.tables.Dispute.DISPUTE;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.dispute.domain.Dispute;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.impl.DSL;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;

/**
 * Reads and writes {@code dispute}. Facts only: the domain decides which change is allowed, and
 * each write here is guarded so that of two runs racing, one wins and the other learns it lost.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class DisputeRepository {

    private final DSLContext dsl;

    /**
     * Inserts the dispute unless one with its id exists ({@code ON CONFLICT DO NOTHING}).
     *
     * @return false if it already existed; nothing was written
     */
    public boolean insertIfNew(Dispute dispute) {
        Money shortfall = dispute.shortfall();
        int inserted =
                dsl.insertInto(DISPUTE)
                        .set(DISPUTE.ID, dispute.id())
                        .set(DISPUTE.PAYMENT_INTENT_ID, dispute.paymentIntentId())
                        .set(DISPUTE.TOP_UP_ID, dispute.topUpId())
                        .set(DISPUTE.AMOUNT, dispute.amount().amount())
                        .set(DISPUTE.CURRENCY, dispute.amount().currency().name())
                        .set(DISPUTE.REASON, dispute.reason())
                        .set(DISPUTE.EVIDENCE_DUE_BY, column(dispute.evidenceDueBy()))
                        .set(DISPUTE.SHORTFALL, shortfall == null ? null : shortfall.amount())
                        .set(DISPUTE.STATUS, dispute.status().name())
                        .set(DISPUTE.OPENED_AT, Timestamps.toColumn(dispute.openedAt()))
                        .set(DISPUTE.CLOSED_AT, column(dispute.closedAt()))
                        .set(DISPUTE.UPDATED_AT, Timestamps.toColumn(dispute.updatedAt()))
                        .onConflictDoNothing()
                        .execute();
        return inserted == 1;
    }

    public Optional<Dispute> find(String id) {
        return dsl.selectFrom(DISPUTE)
                .where(DISPUTE.ID.eq(id))
                .fetchOptional(DisputeRepository::row);
    }

    /**
     * A keyset page of the disputes Stripe opened in {@code [from, to)}, ordered by id (the
     * reconciliation, S-24.4).
     *
     * @param after the last id of the previous page; null for the first
     */
    public List<Dispute> findOpenedBetween(
            Instant from, Instant to, @Nullable String after, int limit) {
        return dsl.selectFrom(DISPUTE)
                .where(DISPUTE.OPENED_AT.ge(Timestamps.toColumn(from)))
                .and(DISPUTE.OPENED_AT.lt(Timestamps.toColumn(to)))
                .and(after == null ? DSL.noCondition() : DISPUTE.ID.gt(after))
                .orderBy(DISPUTE.ID)
                .limit(limit)
                .fetch(DisputeRepository::row);
    }

    /**
     * Writes {@code moved}'s status and closing time, guarded by {@code status = from}.
     *
     * @return false if the stored dispute was not in {@code from} (or is missing): nothing written
     */
    public boolean move(DisputeStatus from, Dispute moved) {
        int updated =
                dsl.update(DISPUTE)
                        .set(DISPUTE.STATUS, moved.status().name())
                        .set(DISPUTE.CLOSED_AT, column(moved.closedAt()))
                        .set(DISPUTE.UPDATED_AT, Timestamps.toColumn(moved.updatedAt()))
                        .where(DISPUTE.ID.eq(moved.id()))
                        .and(DISPUTE.STATUS.eq(from.name()))
                        .execute();
        return updated == 1;
    }

    /**
     * Writes {@code held}'s shortfall, guarded by {@code shortfall IS NULL}: the first hold
     * recorded stays.
     *
     * @return false if a shortfall was already recorded (or the dispute is missing): nothing
     *     written
     * @throws IllegalArgumentException if {@code held} has no shortfall
     */
    public boolean recordShortfall(Dispute held) {
        Money shortfall = held.shortfall();
        if (shortfall == null) {
            throw new IllegalArgumentException("Dispute " + held.id() + " has no shortfall");
        }
        int updated =
                dsl.update(DISPUTE)
                        .set(DISPUTE.SHORTFALL, shortfall.amount())
                        .set(DISPUTE.UPDATED_AT, Timestamps.toColumn(held.updatedAt()))
                        .where(DISPUTE.ID.eq(held.id()))
                        .and(DISPUTE.SHORTFALL.isNull())
                        .execute();
        return updated == 1;
    }

    private static @Nullable OffsetDateTime column(@Nullable Instant instant) {
        return instant == null ? null : Timestamps.toColumn(instant);
    }

    private static @Nullable Instant instant(@Nullable OffsetDateTime column) {
        return column == null ? null : column.toInstant();
    }

    private static Dispute row(Record row) {
        Currency currency = Currency.valueOf(row.get(DISPUTE.CURRENCY));
        BigDecimal shortfall = row.get(DISPUTE.SHORTFALL);
        return new Dispute(
                row.get(DISPUTE.ID),
                row.get(DISPUTE.PAYMENT_INTENT_ID),
                row.get(DISPUTE.TOP_UP_ID),
                new Money(row.get(DISPUTE.AMOUNT), currency),
                row.get(DISPUTE.REASON),
                instant(row.get(DISPUTE.EVIDENCE_DUE_BY)),
                shortfall == null ? null : new Money(shortfall, currency),
                DisputeStatus.valueOf(row.get(DISPUTE.STATUS)),
                row.get(DISPUTE.OPENED_AT).toInstant(),
                instant(row.get(DISPUTE.CLOSED_AT)),
                row.get(DISPUTE.UPDATED_AT).toInstant());
    }
}
