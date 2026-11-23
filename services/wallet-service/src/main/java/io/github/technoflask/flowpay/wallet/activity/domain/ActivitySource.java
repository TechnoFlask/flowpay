package io.github.technoflask.flowpay.wallet.activity.domain;

import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * One kind of money movement, as Activity needs it. Activity states what it needs; the feature that
 * owns the movements answers (Transfer for those sent and those received, Funding, dispute holds,
 * and Pots in M3), so Activity never sees their tables, statuses or decline rules.
 *
 * <p>Contract for implementations:
 *
 * <ul>
 *   <li>Return only what the Wallet's owner may see, and only what {@link ActivityFilter} lets
 *       through. A Transfer's recipient never sees a Declined one, and a sender sees a decline
 *       reason only as {@code SenderDecline} words it.
 *   <li>Return items strictly after {@code before} in {@link ActivityPosition#NEWEST_FIRST} order
 *       (all of them when it is null), in that order, at most {@code limit}.
 *   <li>Order and filter on the instant the movement was decided and its ID, the same pair as
 *       {@link ActivityItem#position()}, so every source pages the same way.
 * </ul>
 */
public interface ActivitySource {

    /**
     * @param filter what the caller asked to include; apply what concerns this source's movements
     * @param before the position of the last item already shown, or null for the newest
     */
    List<ActivityItem> page(
            UUID walletId, ActivityFilter filter, @Nullable ActivityPosition before, int limit);
}
