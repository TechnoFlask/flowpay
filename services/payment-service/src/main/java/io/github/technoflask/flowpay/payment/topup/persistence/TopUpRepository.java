package io.github.technoflask.flowpay.payment.topup.persistence;

import static io.github.technoflask.flowpay.payment.jooq.Keys.UQ_TOP_UP_IDEMPOTENCY_KEY;
import static io.github.technoflask.flowpay.payment.jooq.tables.TopUp.TOP_UP;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.topup.domain.ManualSettlement;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import java.time.Instant;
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
 * Reads and writes {@code top_up}. Facts only: the use cases decide what a state means and which
 * move is allowed.
 *
 * <p>A Top-up is inserted once by the request handler, then moved by the workflow's activities, one
 * guarded update per transition; two moves come from elsewhere: the webhook's late refund failure
 * and the {@code ops} manual settlement. {@code payment_app} may update only the columns a
 * transition writes.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class TopUpRepository {

    private final DSLContext dsl;

    /**
     * Inserts the Top-up unless the Customer already has one with its idempotency key. The unique
     * constraint decides, so of two racing requests exactly one inserts.
     *
     * @return false if a Top-up with the same Customer and key already existed; nothing was written
     */
    public boolean insertIfKeyIsNew(TopUp topUp) {
        int inserted =
                dsl.insertInto(TOP_UP)
                        .set(TOP_UP.ID, topUp.id())
                        .set(TOP_UP.CUSTOMER_ID, topUp.customerId())
                        .set(TOP_UP.IDEMPOTENCY_KEY, topUp.idempotencyKey())
                        .set(TOP_UP.AMOUNT, topUp.amount().amount())
                        .set(TOP_UP.CURRENCY, topUp.amount().currency())
                        .set(TOP_UP.STATE, topUp.state())
                        .set(TOP_UP.WALLET_DECLINE_REASON, topUp.walletDeclineReason())
                        .set(TOP_UP.PAYMENT_INTENT_ID, topUp.paymentIntentId())
                        .set(TOP_UP.REFUND_ID, topUp.refundId())
                        .set(TOP_UP.CREATED_AT, Timestamps.stored(topUp.createdAt()))
                        .set(TOP_UP.UPDATED_AT, Timestamps.stored(topUp.updatedAt()))
                        .onConflictOnConstraint(UQ_TOP_UP_IDEMPOTENCY_KEY)
                        .doNothing()
                        .execute();
        return inserted == 1;
    }

    public Optional<TopUp> find(UUID id) {
        return dsl.selectFrom(TOP_UP).where(TOP_UP.ID.eq(id)).fetchOptional(TopUpRepository::row);
    }

    public Optional<TopUp> findByKey(UUID customerId, String idempotencyKey) {
        return dsl.selectFrom(TOP_UP)
                .where(TOP_UP.CUSTOMER_ID.eq(customerId))
                .and(TOP_UP.IDEMPOTENCY_KEY.eq(idempotencyKey))
                .fetchOptional(TopUpRepository::row);
    }

    /** The Top-up whose PaymentIntent this is: how a refund's events find it. */
    public Optional<TopUp> findByPaymentIntent(String paymentIntentId) {
        return dsl.selectFrom(TOP_UP)
                .where(TOP_UP.PAYMENT_INTENT_ID.eq(paymentIntentId))
                .fetchOptional(TopUpRepository::row);
    }

    /**
     * Who paid the Top-up back by hand and with which payment. Apart from {@link TopUp}, since only
     * operators' requests need it. Empty unless it is REFUNDED_MANUALLY (or was settled before this
     * was recorded).
     */
    public Optional<ManualSettlement> findSettlement(UUID id) {
        return dsl.select(TOP_UP.SETTLED_BY, TOP_UP.SETTLEMENT_REFERENCE)
                .from(TOP_UP)
                .where(TOP_UP.ID.eq(id))
                .and(TOP_UP.SETTLED_BY.isNotNull())
                .fetchOptional(
                        row ->
                                new ManualSettlement(
                                        row.get(TOP_UP.SETTLED_BY),
                                        row.get(TOP_UP.SETTLEMENT_REFERENCE)));
    }

    /**
     * A keyset page of the Top-ups created in {@code [from, to)}, or last changed in it, ordered by
     * id (the reconciliation). Filtered by time, paged by id: correct whatever order the ids have.
     *
     * @param after the last id of the previous page; null for the first
     */
    public List<TopUp> findCreatedOrChangedBetween(
            Instant from, Instant to, @Nullable UUID after, int limit) {
        Instant start = Timestamps.stored(from);
        Instant end = Timestamps.stored(to);
        return dsl.selectFrom(TOP_UP)
                .where(
                        TOP_UP.CREATED_AT
                                .ge(start)
                                .and(TOP_UP.CREATED_AT.lt(end))
                                .or(TOP_UP.UPDATED_AT.ge(start).and(TOP_UP.UPDATED_AT.lt(end))))
                .and(after == null ? DSL.noCondition() : TOP_UP.ID.gt(after))
                .orderBy(TOP_UP.ID)
                .limit(limit)
                .fetch(TopUpRepository::row);
    }

    /**
     * What a move writes besides the state: the fact the new state carries, if any. Null leaves the
     * column as it is.
     */
    public record Written(
            @Nullable String walletDeclineReason,
            @Nullable String paymentIntentId,
            @Nullable String refundId,
            @Nullable ManualSettlement settlement) {

        public static Written nothing() {
            return new Written(null, null, null, null);
        }

        public static Written walletDeclineReason(String reason) {
            return new Written(reason, null, null, null);
        }

        public static Written paymentIntent(String paymentIntentId) {
            return new Written(null, paymentIntentId, null, null);
        }

        public static Written refund(@Nullable String refundId) {
            return new Written(null, null, refundId, null);
        }

        public static Written settlement(ManualSettlement settlement) {
            return new Written(null, null, null, settlement);
        }
    }

    /**
     * Moves the Top-up from {@code from} to {@code to}, guarded by {@code state = from} in the
     * database, writing what the new state carries.
     *
     * @return false if the stored row was not in {@code from} (or is missing): nothing was written
     */
    public boolean move(UUID id, TopUpState from, TopUpState to, Written written, Instant now) {
        var update =
                dsl.update(TOP_UP)
                        .set(TOP_UP.STATE, to)
                        .set(TOP_UP.UPDATED_AT, Timestamps.stored(now));
        if (written.walletDeclineReason() != null) {
            update = update.set(TOP_UP.WALLET_DECLINE_REASON, written.walletDeclineReason());
        }
        if (written.paymentIntentId() != null) {
            update = update.set(TOP_UP.PAYMENT_INTENT_ID, written.paymentIntentId());
        }
        if (written.refundId() != null) {
            update = update.set(TOP_UP.REFUND_ID, written.refundId());
        }
        ManualSettlement settlement = written.settlement();
        if (settlement != null) {
            update =
                    update.set(TOP_UP.SETTLED_BY, settlement.settledBy())
                            .set(TOP_UP.SETTLEMENT_REFERENCE, settlement.reference());
        }
        int updated = update.where(TOP_UP.ID.eq(id)).and(TOP_UP.STATE.eq(from)).execute();
        return updated == 1;
    }

    private static TopUp row(Record row) {
        return new TopUp(
                row.get(TOP_UP.ID),
                row.get(TOP_UP.CUSTOMER_ID),
                row.get(TOP_UP.IDEMPOTENCY_KEY),
                new Money(row.get(TOP_UP.AMOUNT), row.get(TOP_UP.CURRENCY)),
                row.get(TOP_UP.STATE),
                row.get(TOP_UP.WALLET_DECLINE_REASON),
                row.get(TOP_UP.PAYMENT_INTENT_ID),
                row.get(TOP_UP.REFUND_ID),
                row.get(TOP_UP.CREATED_AT),
                row.get(TOP_UP.UPDATED_AT));
    }
}
