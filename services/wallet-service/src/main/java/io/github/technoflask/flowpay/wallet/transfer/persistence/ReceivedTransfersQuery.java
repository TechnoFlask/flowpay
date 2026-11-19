package io.github.technoflask.flowpay.wallet.transfer.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Transfer.TRANSFER;

import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import io.github.technoflask.flowpay.wallet.activity.persistence.ActivityPaging;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;

/**
 * One page of the Transfers a Wallet received, <b>Completed ones only</b>, newest first. The filter
 * is the {@code VIEW_TRANSFER} rule (a recipient never sees a Declined Transfer) applied in the
 * query, so pages come out full and the partial {@code ix_transfer_recipient_completed}, which
 * holds no Declined row, serves it. The policy still has the last word on every row (ADR-0010), so
 * each one carries its parties and real status.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ReceivedTransfersQuery {

    private final DSLContext dsl;

    public List<TransferWithParties> page(
            UUID walletId, @Nullable ActivityPosition before, int limit) {
        return dsl.select(TransferParties.COLUMNS)
                .from(TransferParties.TRANSFER_WITH_PARTIES)
                .where(TRANSFER.RECIPIENT_WALLET_ID.eq(walletId))
                .and(TransferConditions.COMPLETED)
                .and(ActivityPaging.olderThan(TRANSFER.CREATED_AT, TRANSFER.ID, before))
                .orderBy(ActivityPaging.newestFirst(TRANSFER.CREATED_AT, TRANSFER.ID))
                .limit(limit)
                .fetch(TransferParties::withParties);
    }
}
