package io.github.technoflask.flowpay.wallet.transfer.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Transfer.TRANSFER;

import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import io.github.technoflask.flowpay.wallet.activity.protocol.ActivityPaging;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferStatus;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;

/**
 * One page of the Transfers a Wallet received with the given status, newest first. For {@code
 * COMPLETED}, the partial {@code ix_transfer_recipient_completed} serves it. Each row as stored,
 * with its parties and real status: what the recipient may see of it is the caller's to decide.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ReceivedTransfersQuery {

    private final DSLContext dsl;

    public List<TransferWithParties> page(
            UUID walletId, TransferStatus status, @Nullable ActivityPosition before, int limit) {
        return dsl.selectFrom(TRANSFER)
                .where(TRANSFER.RECIPIENT_WALLET_ID.eq(walletId))
                .and(TransferConditions.statusIs(status))
                .and(ActivityPaging.olderThan(TRANSFER.CREATED_AT, TRANSFER.ID, before))
                .orderBy(ActivityPaging.newestFirst(TRANSFER.CREATED_AT, TRANSFER.ID))
                .limit(limit)
                .fetch(TransferParties::withParties);
    }
}
