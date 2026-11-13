package io.github.technoflask.flowpay.wallet.transfer.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Transfer.TRANSFER;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivitySource;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Repository;

/**
 * The Transfers a Wallet received, for its Activity: <b>Completed ones only</b>. A recipient never
 * sees a Transfer that was Declined, nor that someone tried to send one; this query is the only way
 * Activity reaches a Wallet's received Transfers, so it can't return one. Served by the partial
 * {@code ix_transfer_recipient_completed}, which holds no Declined row at all.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ReceivedTransfersActivity implements ActivitySource {

    private final DSLContext dsl;

    @Override
    public List<ActivityItem> page(UUID walletId, ActivityPosition before, int limit) {
        return dsl.select(
                        TRANSFER.ID,
                        TRANSFER.SENDER_HANDLE,
                        TRANSFER.AMOUNT,
                        TRANSFER.CURRENCY,
                        TRANSFER.CREATED_AT)
                .from(TRANSFER)
                .where(TRANSFER.RECIPIENT_WALLET_ID.eq(walletId))
                .and(TransferConditions.COMPLETED)
                .and(TransferConditions.olderThan(before))
                .orderBy(TRANSFER.CREATED_AT.desc(), TRANSFER.ID.desc())
                .limit(limit)
                .fetch(ReceivedTransfersActivity::item);
    }

    private static ActivityItem item(Record row) {
        return new ActivityItem(
                row.get(TRANSFER.ID),
                ActivityItem.Kind.TRANSFER,
                ActivityItem.Direction.IN,
                new Money(row.get(TRANSFER.AMOUNT), Currency.valueOf(row.get(TRANSFER.CURRENCY))),
                ActivityItem.Status.COMPLETED,
                null,
                new Handle(row.get(TRANSFER.SENDER_HANDLE)),
                row.get(TRANSFER.CREATED_AT).toInstant());
    }
}
