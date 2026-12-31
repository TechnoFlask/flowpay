package io.github.technoflask.flowpay.wallet.transfer.protocol;

import io.github.technoflask.flowpay.wallet.activity.domain.ActivityFilter;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivitySource;
import io.github.technoflask.flowpay.wallet.transfer.domain.Transfer;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferStatus;
import io.github.technoflask.flowpay.wallet.transfer.persistence.ReceivedTransfersQuery;
import io.github.technoflask.flowpay.wallet.transfer.persistence.TransferWithParties;
import io.github.technoflask.flowpay.wallet.transfer.policy.TransferVisibility;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The Transfers a Wallet received, as its Activity shows them: Completed ones only (a recipient
 * never sees a Declined one), each one the policy allows.
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ReceivedTransfersActivitySource implements ActivitySource {

    private final ReceivedTransfersQuery query;
    private final TransferVisibility visibility;

    @Override
    public List<ActivityItem> page(
            UUID walletId, ActivityFilter filter, @Nullable ActivityPosition before, int limit) {
        // A Transfer is never Cancelled: the filter has nothing to remove here.
        List<TransferWithParties> listed =
                query.page(walletId, TransferStatus.COMPLETED, before, limit);
        List<Transfer> allowed = visibility.allowed(listed);
        return allowed.stream().map(ReceivedTransfersActivitySource::item).toList();
    }

    private static ActivityItem item(Transfer transfer) {
        return ActivityItem.received(
                transfer.id(),
                transfer.amount(),
                transfer.senderHandle(),
                transfer.noteText(),
                transfer.createdAt());
    }
}
