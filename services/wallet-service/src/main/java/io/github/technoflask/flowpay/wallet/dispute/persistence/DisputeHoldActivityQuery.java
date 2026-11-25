package io.github.technoflask.flowpay.wallet.dispute.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.DisputeHold.DISPUTE_HOLD;

import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import io.github.technoflask.flowpay.wallet.activity.persistence.ActivityPaging;
import io.github.technoflask.flowpay.wallet.dispute.domain.DisputeHold;
import io.github.technoflask.flowpay.wallet.dispute.domain.DisputeHoldStatus;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;

/**
 * A page of a Wallet's dispute holds that moved money, as Activity pages, in two lists: by when the
 * money was held, and the released ones by when it came back. Each is keyset-paged on its instant
 * and the Journal Entry that moved the money, served by its partial index. Returns holds as stored;
 * the use case turns them into items.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class DisputeHoldActivityQuery {

    private final DSLContext dsl;

    /**
     * Holds of more than zero, newest {@code held_at} first: {@code ix_dispute_hold_wallet_held}.
     */
    public List<DisputeHold> held(UUID walletId, @Nullable ActivityPosition before, int limit) {
        return dsl.selectFrom(DISPUTE_HOLD)
                .where(DISPUTE_HOLD.WALLET_ID.eq(walletId))
                .and(DISPUTE_HOLD.HELD_AMOUNT.gt(BigDecimal.ZERO))
                .and(
                        ActivityPaging.olderThan(
                                DISPUTE_HOLD.HELD_AT, DISPUTE_HOLD.HOLD_JOURNAL_ENTRY_ID, before))
                .orderBy(
                        ActivityPaging.newestFirst(
                                DISPUTE_HOLD.HELD_AT, DISPUTE_HOLD.HOLD_JOURNAL_ENTRY_ID))
                .limit(limit)
                .fetch(DisputeHoldRepository::hold);
    }

    /**
     * Released holds of more than zero, newest {@code resolved_at} first: {@code
     * ix_dispute_hold_wallet_released}.
     */
    public List<DisputeHold> released(UUID walletId, @Nullable ActivityPosition before, int limit) {
        return dsl.selectFrom(DISPUTE_HOLD)
                .where(DISPUTE_HOLD.WALLET_ID.eq(walletId))
                .and(DISPUTE_HOLD.STATUS.eq(DisputeHoldStatus.RELEASED.name()))
                .and(DISPUTE_HOLD.HELD_AMOUNT.gt(BigDecimal.ZERO))
                .and(
                        ActivityPaging.olderThan(
                                DISPUTE_HOLD.RESOLVED_AT,
                                DISPUTE_HOLD.RESOLUTION_JOURNAL_ENTRY_ID,
                                before))
                .orderBy(
                        ActivityPaging.newestFirst(
                                DISPUTE_HOLD.RESOLVED_AT, DISPUTE_HOLD.RESOLUTION_JOURNAL_ENTRY_ID))
                .limit(limit)
                .fetch(DisputeHoldRepository::hold);
    }
}
