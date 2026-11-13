package io.github.technoflask.flowpay.wallet.transfer.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Transfer.TRANSFER;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivitySource;
import io.github.technoflask.flowpay.wallet.activity.persistence.ActivityPaging;
import io.github.technoflask.flowpay.wallet.transfer.domain.SenderDecline;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferDeclineReason;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferStatus;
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
 * ix_transfer_sender}. A Declined one shows its reason only through {@link
 * SenderDecline#reasonFor}, the mapping the Transfer's own endpoint and event use: a sender never
 * learns the recipient's precise reason.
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
                .and(ActivityPaging.olderThan(TRANSFER.CREATED_AT, TRANSFER.ID, before))
                .orderBy(ActivityPaging.newestFirst(TRANSFER.CREATED_AT, TRANSFER.ID))
                .limit(limit)
                .fetch(SentTransfersActivity::item);
    }

    private static ActivityItem item(Record row) {
        return ActivityItem.sent(
                row.get(TRANSFER.ID),
                new Money(row.get(TRANSFER.AMOUNT), Currency.valueOf(row.get(TRANSFER.CURRENCY))),
                status(TransferStatus.valueOf(row.get(TRANSFER.STATUS))),
                shownToSender(row.get(TRANSFER.DECLINE_REASON)),
                new Handle(row.get(TRANSFER.RECIPIENT_HANDLE)),
                row.get(TRANSFER.CREATED_AT).toInstant());
    }

    /** Through Transfer's own enum, so a new status fails to compile here, not at runtime. */
    private static ActivityItem.Status status(TransferStatus status) {
        return switch (status) {
            case COMPLETED -> ActivityItem.Status.COMPLETED;
            case DECLINED -> ActivityItem.Status.DECLINED;
        };
    }

    private static String shownToSender(String precise) {
        return precise == null
                ? null
                : SenderDecline.reasonFor(TransferDeclineReason.valueOf(precise)).name();
    }
}
