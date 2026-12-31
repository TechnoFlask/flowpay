package io.github.technoflask.flowpay.wallet.transfer.protocol;

import io.github.technoflask.flowpay.wallet.activity.domain.ActivityFilter;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem.MovementStatus;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivitySource;
import io.github.technoflask.flowpay.wallet.transfer.domain.SenderDecline;
import io.github.technoflask.flowpay.wallet.transfer.domain.Transfer;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferStatus;
import io.github.technoflask.flowpay.wallet.transfer.persistence.SentTransfersQuery;
import io.github.technoflask.flowpay.wallet.transfer.persistence.TransferWithParties;
import io.github.technoflask.flowpay.wallet.transfer.policy.TransferVisibility;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The Transfers a Wallet sent, as its Activity shows them: each one the policy allows, a Declined
 * one with the reason its sender may see ({@link Transfer#senderDecline()}, the same mapping the
 * Transfer's own endpoint and event use), never the recipient's precise one.
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class SentTransfersActivitySource implements ActivitySource {

    private final SentTransfersQuery query;
    private final TransferVisibility visibility;

    @Override
    public List<ActivityItem> page(
            UUID walletId, ActivityFilter filter, @Nullable ActivityPosition before, int limit) {
        // A Transfer is never Cancelled: the filter has nothing to remove here.
        List<TransferWithParties> listed = query.page(walletId, before, limit);
        List<Transfer> allowed = visibility.allowed(listed);
        return allowed.stream().map(SentTransfersActivitySource::item).toList();
    }

    private static ActivityItem item(Transfer transfer) {
        return ActivityItem.sent(
                transfer.id(),
                transfer.amount(),
                status(transfer.status()),
                shownReason(transfer),
                transfer.recipientHandle(),
                transfer.noteText(),
                transfer.createdAt());
    }

    /** Through Transfer's own enum, so a new status fails to compile here, not at runtime. */
    private static MovementStatus status(TransferStatus status) {
        return switch (status) {
            case COMPLETED -> MovementStatus.COMPLETED;
            case DECLINED -> MovementStatus.DECLINED;
        };
    }

    /** Null for a Completed Transfer, which has no decline. */
    private static @Nullable String shownReason(Transfer transfer) {
        return transfer.senderDecline()
                .map(SenderDecline::reason)
                .map(SenderDecline.Reason::code)
                .orElse(null);
    }
}
