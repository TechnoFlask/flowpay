package io.github.technoflask.flowpay.wallet.funding.protocol;

import io.github.technoflask.flowpay.wallet.activity.domain.ActivityFilter;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem.MovementStatus;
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
import org.springframework.stereotype.Component;

/**
 * A Wallet's Fundings, as its Activity shows them: Pending ones at once, Completed and Declined
 * ones, and Cancelled ones only when asked for, since an abandoned top-up moved no money. Each sits
 * at the instant it was opened, so a Pending one keeps its place when it settles. Funding is the
 * Customer's own money coming in, so a Declined one shows its reason as recorded.
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class FundingActivitySource implements ActivitySource {

    private static final Set<FundingStatus> SHOWN =
            EnumSet.of(FundingStatus.PENDING, FundingStatus.COMPLETED, FundingStatus.DECLINED);

    private static final Set<FundingStatus> SHOWN_WITH_CANCELLED =
            EnumSet.allOf(FundingStatus.class);

    private final FundingActivityQuery query;

    @Override
    public List<ActivityItem> page(
            UUID walletId, ActivityFilter filter, @Nullable ActivityPosition before, int limit) {
        List<Funding> fundings = query.page(walletId, statusesFor(filter), before, limit);
        return fundings.stream().map(FundingActivitySource::item).toList();
    }

    private static Set<FundingStatus> statusesFor(ActivityFilter filter) {
        return switch (filter) {
            case DEFAULT -> SHOWN;
            case WITH_CANCELLED -> SHOWN_WITH_CANCELLED;
        };
    }

    private static ActivityItem item(Funding funding) {
        FundingDeclineReason reason = funding.declineReason();
        return ActivityItem.funding(
                funding.id(),
                funding.amount(),
                status(funding.status()),
                reason == null ? null : reason.code(),
                funding.createdAt());
    }

    /** Through Funding's own enum, so a new status fails to compile here, not at runtime. */
    private static MovementStatus status(FundingStatus status) {
        return switch (status) {
            case PENDING -> MovementStatus.PENDING;
            case COMPLETED -> MovementStatus.COMPLETED;
            case DECLINED -> MovementStatus.DECLINED;
            case CANCELLED -> MovementStatus.CANCELLED;
        };
    }
}
