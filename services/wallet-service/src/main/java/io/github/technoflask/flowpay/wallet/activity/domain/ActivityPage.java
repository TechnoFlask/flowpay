package io.github.technoflask.flowpay.wallet.activity.domain;

import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * One page of a Wallet's Activity, newest first.
 *
 * @param next where the following page starts, or null when this is the last
 */
public record ActivityPage(List<ActivityItem> items, ActivityPosition next) {

    public ActivityPage {
        items = List.copyOf(items);
    }

    /**
     * Merges what each source returned for the same cursor into one page. Each source is asked for
     * {@code limit + 1} items: the newest {@code limit + 1} of all of them are then among what was
     * returned, so the page is exact, and the extra item only says whether another page follows,
     * without a count.
     *
     * @param fromEachSource every source's answer, each at most {@code limit + 1} items
     */
    public static ActivityPage merge(Collection<List<ActivityItem>> fromEachSource, int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive: " + limit);
        }
        List<ActivityItem> newest =
                fromEachSource.stream()
                        .flatMap(List::stream)
                        .map(Objects::requireNonNull)
                        .sorted(
                                (a, b) ->
                                        ActivityPosition.NEWEST_FIRST.compare(
                                                a.position(), b.position()))
                        .limit(limit + 1L)
                        .toList();
        if (newest.size() <= limit) {
            return new ActivityPage(newest, null);
        }
        List<ActivityItem> page = newest.subList(0, limit);
        return new ActivityPage(page, page.getLast().position());
    }
}
