package io.github.technoflask.flowpay.wallet.transfer.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Transfer.TRANSFER;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivitySource;
import io.github.technoflask.flowpay.wallet.transfer.domain.SenderDecline;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferDeclineReason;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Repository;

/**
 * The Transfers a Wallet sent, Completed and Declined, for its Activity, served by {@code
 * ix_transfer_sender}. A Declined one shows the reason only as {@link SenderDecline} words it, the
 * same mapping as the Transfer's own endpoint: a sender never learns the recipient's precise
 * reason.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class SentTransfersActivity implements ActivitySource {

    private final DSLContext dsl;

    @Override
    public List<ActivityItem> page(UUID walletId, ActivityPosition before, int limit) {
        return dsl.select(
                        TRANSFER.ID,
                        TRANSFER.RECIPIENT_HANDLE,
                        TRANSFER.AMOUNT,
                        TRANSFER.CURRENCY,
                        TRANSFER.STATUS,
                        TRANSFER.DECLINE_REASON,
                        TRANSFER.CREATED_AT)
                .from(TRANSFER)
                .where(TRANSFER.SENDER_WALLET_ID.eq(walletId))
                .and(TransferConditions.olderThan(before))
                .orderBy(TRANSFER.CREATED_AT.desc(), TRANSFER.ID.desc())
                .limit(limit)
                .fetch(SentTransfersActivity::item);
    }

    private static ActivityItem item(Record row) {
        ActivityItem.Status status = ActivityItem.Status.valueOf(row.get(TRANSFER.STATUS));
        String precise = row.get(TRANSFER.DECLINE_REASON);
        return new ActivityItem(
                row.get(TRANSFER.ID),
                ActivityItem.Kind.TRANSFER,
                ActivityItem.Direction.OUT,
                new Money(row.get(TRANSFER.AMOUNT), Currency.valueOf(row.get(TRANSFER.CURRENCY))),
                status,
                precise == null ? null : shownToSender(TransferDeclineReason.valueOf(precise)),
                new Handle(row.get(TRANSFER.RECIPIENT_HANDLE)),
                row.get(TRANSFER.CREATED_AT).toInstant());
    }

    private static String shownToSender(TransferDeclineReason precise) {
        return SenderDecline.of(precise, null).reason().name();
    }
}
