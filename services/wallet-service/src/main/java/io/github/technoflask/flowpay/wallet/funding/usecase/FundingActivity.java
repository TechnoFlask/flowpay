package io.github.technoflask.flowpay.wallet.funding.usecase;

import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivitySource;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingDeclineReason;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingStatus;
import io.github.technoflask.flowpay.wallet.funding.persistence.FundingActivityQuery;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * A Wallet's Fundings, as its Activity shows them. Funding is the Customer's own money coming in,
 * so a Declined one shows its reason as recorded.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class FundingActivity implements ActivitySource {

    private final FundingActivityQuery query;

    @Override
    public List<ActivityItem> page(UUID walletId, @Nullable ActivityPosition before, int limit) {
        List<Funding> fundings = query.page(walletId, before, limit);
        return fundings.stream().map(FundingActivity::item).toList();
    }

    private static ActivityItem item(Funding funding) {
        ActivityItem.Status status = status(funding.status());
        FundingDeclineReason reason = funding.declineReason();
        String shownReason = reason == null ? null : reason.name();
        return ActivityItem.funding(
                funding.id(), funding.amount(), status, shownReason, funding.createdAt());
    }

    /** Through Funding's own enum, so a new status fails to compile here, not at runtime. */
    private static ActivityItem.Status status(FundingStatus status) {
        return switch (status) {
            case COMPLETED -> ActivityItem.Status.COMPLETED;
            case DECLINED -> ActivityItem.Status.DECLINED;
            // Interim until #50 step 7: the query lists only settled-at-once statuses for now.
            case PENDING, CANCELLED ->
                    throw new IllegalStateException("Activity does not list " + status + " yet");
        };
    }
}
