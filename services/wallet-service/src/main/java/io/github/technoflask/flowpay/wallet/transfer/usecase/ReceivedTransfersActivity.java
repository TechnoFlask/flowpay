package io.github.technoflask.flowpay.wallet.transfer.usecase;

import io.github.technoflask.flowpay.wallet.activity.domain.ActivityFilter;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivitySource;
import io.github.technoflask.flowpay.wallet.transfer.domain.Transfer;
import io.github.technoflask.flowpay.wallet.transfer.persistence.ReceivedTransfersQuery;
import io.github.technoflask.flowpay.wallet.transfer.persistence.TransferWithParties;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * The Transfers a Wallet received, as its Activity shows them: Completed ones only, each one the
 * policy allows.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ReceivedTransfersActivity implements ActivitySource {

    private final ReceivedTransfersQuery query;
    private final ShownTransfers shown;

    @Override
    public List<ActivityItem> page(
            UUID walletId, ActivityFilter filter, @Nullable ActivityPosition before, int limit) {
        // A Transfer is never Cancelled: the filter has nothing to remove here.
        List<TransferWithParties> listed = query.page(walletId, before, limit);
        List<Transfer> allowed = shown.allowed(listed);
        return allowed.stream().map(ReceivedTransfersActivity::item).toList();
    }

    private static ActivityItem item(Transfer transfer) {
        return ActivityItem.received(
                transfer.id(), transfer.amount(), transfer.senderHandle(), transfer.createdAt());
    }
}
