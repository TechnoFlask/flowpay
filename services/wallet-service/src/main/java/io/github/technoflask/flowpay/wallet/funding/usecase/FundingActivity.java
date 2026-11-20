package io.github.technoflask.flowpay.wallet.funding.usecase;

import io.github.technoflask.flowpay.wallet.activity.domain.ActivityFilter;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivitySource;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingDeclineReason;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingStatus;
import io.github.technoflask.flowpay.wallet.funding.persistence.FundingActivityQuery;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * A Wallet's Fundings, as its Activity shows them (S-18.11): Pending ones at once, Completed and
 * Declined ones, and Cancelled ones only when asked for, since an abandoned top-up moved no money.
 * Each sits at the instant it was opened, so a Pending one keeps its place when it settles. Funding
 * is the Customer's own money coming in, so a Declined one shows its reason as recorded.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class FundingActivity implements ActivitySource {

    private final FundingActivityQuery query;

    private static final Set<FundingStatus> SHOWN =
            EnumSet.of(FundingStatus.PENDING, FundingStatus.COMPLETED, FundingStatus.DECLINED);

    @Override
    public List<ActivityItem> page(
            UUID walletId, ActivityFilter filter, @Nullable ActivityPosition before, int limit) {
        List<Funding> fundings = query.page(walletId, statusesFor(filter), before, limit);
        return fundings.stream().map(FundingActivity::item).toList();
    }

    private static Set<FundingStatus> statusesFor(ActivityFilter filter) {
        if (!filter.includeCancelled()) {
            return SHOWN;
        }
        Set<FundingStatus> withCancelled = EnumSet.copyOf(SHOWN);
        withCancelled.add(FundingStatus.CANCELLED);
        return withCancelled;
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
            case PENDING -> ActivityItem.Status.PENDING;
            case COMPLETED -> ActivityItem.Status.COMPLETED;
            case DECLINED -> ActivityItem.Status.DECLINED;
            case CANCELLED -> ActivityItem.Status.CANCELLED;
        };
    }
}
