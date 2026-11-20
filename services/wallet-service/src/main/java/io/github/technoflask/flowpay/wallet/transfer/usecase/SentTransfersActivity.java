package io.github.technoflask.flowpay.wallet.transfer.usecase;

import io.github.technoflask.flowpay.wallet.activity.domain.ActivityFilter;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivitySource;
import io.github.technoflask.flowpay.wallet.transfer.domain.SenderDecline;
import io.github.technoflask.flowpay.wallet.transfer.domain.Transfer;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferStatus;
import io.github.technoflask.flowpay.wallet.transfer.persistence.SentTransfersQuery;
import io.github.technoflask.flowpay.wallet.transfer.persistence.TransferWithParties;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * The Transfers a Wallet sent, as its Activity shows them: each one the policy allows, a Declined
 * one with the reason its sender may see ({@link Transfer#senderDecline()}, the same mapping the
 * Transfer's own endpoint and event use), never the recipient's precise one.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class SentTransfersActivity implements ActivitySource {

    private final SentTransfersQuery query;
    private final ShownTransfers shown;

    @Override
    public List<ActivityItem> page(
            UUID walletId, ActivityFilter filter, @Nullable ActivityPosition before, int limit) {
        // A Transfer is never Cancelled: the filter has nothing to remove here.
        List<TransferWithParties> listed = query.page(walletId, before, limit);
        List<Transfer> allowed = shown.allowed(listed);
        return allowed.stream().map(SentTransfersActivity::item).toList();
    }

    private static ActivityItem item(Transfer transfer) {
        ActivityItem.Status status = status(transfer.status());
        String shownReason = shownReason(transfer);
        return ActivityItem.sent(
                transfer.id(),
                transfer.amount(),
                status,
                shownReason,
                transfer.recipientHandle(),
                transfer.createdAt());
    }

    /** Through Transfer's own enum, so a new status fails to compile here, not at runtime. */
    private static ActivityItem.Status status(TransferStatus status) {
        return switch (status) {
            case COMPLETED -> ActivityItem.Status.COMPLETED;
            case DECLINED -> ActivityItem.Status.DECLINED;
        };
    }

    /** Null for a Completed Transfer, which has no decline. */
    private static @Nullable String shownReason(Transfer transfer) {
        return transfer.senderDecline().map(SenderDecline::reason).map(Enum::name).orElse(null);
    }
}
