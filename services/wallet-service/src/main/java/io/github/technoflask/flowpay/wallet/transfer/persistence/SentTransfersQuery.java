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
 * One page of the Transfers a Wallet sent, Completed and Declined, newest first, served by {@code
 * ix_transfer_sender}. Each row as stored, with its parties: what the sender may see of it is the
 * use case's to decide.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class SentTransfersQuery {

    private final DSLContext dsl;

    public List<TransferWithParties> page(
            UUID walletId, @Nullable ActivityPosition before, int limit) {
        return dsl.select(TransferParties.COLUMNS)
                .from(TransferParties.TRANSFER_WITH_PARTIES)
                .where(TRANSFER.SENDER_WALLET_ID.eq(walletId))
                .and(ActivityPaging.olderThan(TRANSFER.CREATED_AT, TRANSFER.ID, before))
                .orderBy(ActivityPaging.newestFirst(TRANSFER.CREATED_AT, TRANSFER.ID))
                .limit(limit)
                .fetch(TransferParties::withParties);
    }
}
