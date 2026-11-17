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
     * How many items to ask each source for, for a page of {@code limit}: one more, which only says
     * whether another page follows, without a count. {@link #merge} expects exactly this.
     */
    public static int fetchSize(int limit) {
        requirePositive(limit);
        return limit + 1;
    }

    /**
     * Merges what each source returned for the same cursor into one page. Each source gave at most
     * {@link #fetchSize} items, its newest after the cursor, so the newest {@code fetchSize} of all
     * of them are among what was returned and the page is exact.
     *
     * @param fromEachSource every source's answer, each at most {@code fetchSize(limit)} items
     */
    public static ActivityPage merge(Collection<List<ActivityItem>> fromEachSource, int limit) {
        List<ActivityItem> newest =
                fromEachSource.stream()
                        .flatMap(List::stream)
                        .sorted(NEWEST_FIRST)
                        .limit(fetchSize(limit))
                        .toList();
        if (newest.size() <= limit) {
            return new ActivityPage(newest, null);
        }
        List<ActivityItem> page = newest.subList(0, limit);
        return new ActivityPage(page, page.getLast().position());
    }

    private static void requirePositive(int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive: " + limit);
        }
    }
}
