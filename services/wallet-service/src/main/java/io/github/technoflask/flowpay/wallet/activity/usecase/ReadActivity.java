package io.github.technoflask.flowpay.wallet.activity.usecase;

import io.github.technoflask.flowpay.wallet.activity.domain.ActivityFilter;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPage;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivitySource;
import io.github.technoflask.flowpay.wallet.shared.Months;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.protocol.FindWallet;
import io.github.technoflask.flowpay.wallet.wallet.protocol.WalletNotProvisionedException;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * A page of the caller's Activity, newest first: every {@link ActivitySource} asked for the same
 * cursor, merged into one page. A read-only view, found by the token's {@code sub}, so there is no
 * other Customer's Activity to ask for.
 *
 * <p>REPEATABLE READ, so every source reads one snapshot. Under READ COMMITTED each query sees
 * whatever had committed when it started, and a page could skip a movement for good: the Funding
 * query runs before a Funding commits, then the Funding and a Transfer it paid for both commit, and
 * the Transfer query returns the Transfer and older ones. The page ends below the Funding, so the
 * next page starts below it too. Read-only, so it never fails to serialize. Display only, never for
 * a check.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ReadActivity {

    private final FindWallet wallets;
    private final List<ActivitySource> sources;

    /**
     * @param filter what to include beyond the default
     * @param month the only month to list, or null for all of them
     * @param before the previous page's {@link ActivityPage#next()}, or null for the newest
     * @param limit how many items at most, positive (the API bounds it)
     * @throws WalletNotProvisionedException if the Customer has no Wallet yet
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ActivityPage page(
            UUID customerId,
            ActivityFilter filter,
            @Nullable YearMonth month,
            @Nullable ActivityPosition before,
            int limit) {
        Wallet wallet = wallets.provisionedFor(customerId);
        ActivityPosition start = month == null ? before : within(month, before);
        Instant earliest = month == null ? Instant.MIN : Months.startOf(month);
        // One more than the page, which only says whether another follows: what merge expects.
        List<List<ActivityItem>> fromEachSource =
                sources.stream()
                        .map(source -> source.page(wallet.id(), filter, start, limit + 1))
                        .map(items -> since(earliest, items))
                        .toList();
        return ActivityPage.merge(fromEachSource, limit);
    }

    /**
     * Where to start in {@code month}: at the cursor, or at the month's end if the cursor is newer
     * or there is none. So a source only ever reads a page's worth of rows, however old the month.
     */
    private static ActivityPosition within(YearMonth month, @Nullable ActivityPosition before) {
        // No ID sorts below this one: everything before the instant follows it, and nothing at it.
        ActivityPosition end =
                new ActivityPosition(Months.startOf(month.plusMonths(1)), new UUID(0, 0));
        return before == null || ActivityPosition.NEWEST_FIRST.compare(before, end) < 0
                ? end
                : before;
    }

    /** Cut before the merge, so that an older item never says that another page follows. */
    private static List<ActivityItem> since(Instant earliest, List<ActivityItem> newestFirst) {
        return newestFirst.stream()
                .takeWhile(item -> !item.position().occurredAt().isBefore(earliest))
                .toList();
    }
}
