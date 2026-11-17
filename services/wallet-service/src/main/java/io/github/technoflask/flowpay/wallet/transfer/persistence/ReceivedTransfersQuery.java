package io.github.technoflask.flowpay.wallet.transfer.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Transfer.TRANSFER;
import static io.github.technoflask.flowpay.wallet.transfer.persistence.TransferParties.RECIPIENT;
import static io.github.technoflask.flowpay.wallet.transfer.persistence.TransferParties.SENDER;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import io.github.technoflask.flowpay.wallet.activity.persistence.ActivityPaging;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;

/**
 * The Transfers a Wallet received, for its Activity: <b>Completed ones only</b>. The filter is the
 * {@code VIEW_TRANSFER} rule (a recipient never sees a Declined Transfer) applied in the query, so
 * pages come out full and the partial {@code ix_transfer_recipient_completed}, which holds no
 * Declined row, serves it. The policy still has the last word on every row (ADR-0010), so each one
 * carries its parties and real status.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ReceivedTransfersQuery {

    private final DSLContext dsl;

    public List<ListedTransfer> page(UUID walletId, @Nullable ActivityPosition before, int limit) {
        return dsl.select(
                        TRANSFER.ID,
                        TRANSFER.SENDER_HANDLE,
                        TRANSFER.AMOUNT,
                        TRANSFER.CURRENCY,
                        TRANSFER.STATUS,
                        TRANSFER.CREATED_AT,
                        SENDER.CUSTOMER_ID,
                        RECIPIENT.CUSTOMER_ID)
                .from(TransferParties.TRANSFER_WITH_PARTIES)
                .where(TRANSFER.RECIPIENT_WALLET_ID.eq(walletId))
                .and(TransferConditions.COMPLETED)
                .and(ActivityPaging.olderThan(TRANSFER.CREATED_AT, TRANSFER.ID, before))
                .orderBy(ActivityPaging.newestFirst(TRANSFER.CREATED_AT, TRANSFER.ID))
                .limit(limit)
                .fetch(row -> new ListedTransfer(item(row), TransferParties.resource(row)));
    }

    private static ActivityItem item(Record row) {
        return ActivityItem.received(
                row.get(TRANSFER.ID),
                new Money(row.get(TRANSFER.AMOUNT), Currency.valueOf(row.get(TRANSFER.CURRENCY))),
                new Handle(row.get(TRANSFER.SENDER_HANDLE)),
                row.get(TRANSFER.CREATED_AT).toInstant());
    }
}
