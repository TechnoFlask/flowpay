package io.github.technoflask.flowpay.wallet.dispute.protocol;

import io.github.technoflask.flowpay.wallet.activity.domain.ActivityFilter;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem.HoldStatus;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivitySource;
import io.github.technoflask.flowpay.wallet.dispute.domain.DisputeHold;
import io.github.technoflask.flowpay.wallet.dispute.persistence.DisputeHoldActivityQuery;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * A Wallet's dispute holds, as its Activity shows them. Activity lists money moving in and out of
 * the Main Balance, so a hold that moved money is up to two items:
 *
 * <ul>
 *   <li>the money held: OUT, at the instant it was held, where it stays. Its status follows the
 *       dispute: {@code HELD}, then {@code RELEASED} or {@code LOST};
 *   <li>on a win, the money coming back: IN, {@code COMPLETED}, at the instant it was released.
 * </ul>
 *
 * A loss adds no item: the money left the Main Balance at the hold, and the forfeit moves it from
 * the Disputed account, which Activity doesn't list. A hold of zero (the Customer had already spent
 * the money) moved nothing and is not listed. Both items carry the disputed top-up's Funding, so
 * the Customer can see which payment it was. Nothing to filter: a hold is never Cancelled.
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class DisputeHoldActivitySource implements ActivitySource {

    private static final Comparator<ActivityItem> NEWEST_FIRST =
            Comparator.comparing(ActivityItem::position, ActivityPosition.NEWEST_FIRST);

    private final DisputeHoldActivityQuery query;

    @Override
    public List<ActivityItem> page(
            UUID walletId, ActivityFilter filter, @Nullable ActivityPosition before, int limit) {
        Stream<ActivityItem> held =
                query.held(walletId, before, limit).stream()
                        .map(DisputeHoldActivitySource::heldItem);
        Stream<ActivityItem> released =
                query.released(walletId, before, limit).stream()
                        .map(DisputeHoldActivitySource::releasedItem);
        return Stream.concat(held, released).sorted(NEWEST_FIRST).limit(limit).toList();
    }

    private static ActivityItem heldItem(DisputeHold hold) {
        return ActivityItem.disputeHold(
                Objects.requireNonNull(hold.holdJournalEntryId(), "holdJournalEntryId"),
                hold.heldAmount(),
                status(hold),
                hold.fundingId(),
                hold.heldAt());
    }

    private static ActivityItem releasedItem(DisputeHold hold) {
        return ActivityItem.disputeRelease(
                Objects.requireNonNull(hold.resolutionJournalEntryId(), "resolutionJournalEntryId"),
                hold.heldAmount(),
                hold.fundingId(),
                Objects.requireNonNull(hold.resolvedAt(), "resolvedAt"));
    }

    /** Through the hold's own enum, so a new status fails to compile here, not at runtime. */
    private static HoldStatus status(DisputeHold hold) {
        return switch (hold.status()) {
            case HELD -> HoldStatus.HELD;
            case RELEASED -> HoldStatus.RELEASED;
            case FORFEITED -> HoldStatus.LOST;
        };
    }
}
