package io.github.technoflask.flowpay.wallet.transfer.usecase;

import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivitySource;
import io.github.technoflask.flowpay.wallet.transfer.persistence.SentTransfersQuery;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** The Transfers a Wallet sent, as its Activity shows them: each one the policy allows. */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class SentTransfersActivity implements ActivitySource {

    private final SentTransfersQuery query;
    private final ShownTransfers shown;

    @Override
    public List<ActivityItem> page(UUID walletId, @Nullable ActivityPosition before, int limit) {
        return shown.items(query.page(walletId, before, limit));
    }
}
