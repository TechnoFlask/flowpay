package io.github.technoflask.flowpay.wallet.activity.domain;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * One page of a Wallet's Activity, newest first.
 *
 * @param next where the following page starts, or null when this is the last
 */
public record ActivityPage(List<ActivityItem> items, @Nullable ActivityPosition next) {

    private static final Comparator<ActivityItem> NEWEST_FIRST =
            Comparator.comparing(ActivityItem::position, ActivityPosition.NEWEST_FIRST);

    public ActivityPage {
        items = List.copyOf(items);
    }

    /**
     * Merges what each source returned for the same cursor into one page. Each source was asked for
     * {@code limit + 1} items, its newest after the cursor: the one extra only says whether another
     * page follows, without a count. So the newest {@code limit + 1} of all of them are among what
     * was returned and the page is exact. The caller asks every source for exactly {@code limit +
     * 1}.
     *
     * @param fromEachSource every source's answer, each at most {@code limit + 1} items
     * @throws IllegalArgumentException if {@code limit} is below one
     */
    public static ActivityPage merge(Collection<List<ActivityItem>> fromEachSource, int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("A page holds at least one item, not " + limit);
        }
        List<ActivityItem> newest =
                fromEachSource.stream()
                        .flatMap(List::stream)
                        .sorted(NEWEST_FIRST)
                        .limit(limit + 1)
                        .toList();
        if (newest.size() <= limit) {
            return new ActivityPage(newest, null);
        }
        List<ActivityItem> page = newest.subList(0, limit);
        return new ActivityPage(page, page.getLast().position());
    }
}
