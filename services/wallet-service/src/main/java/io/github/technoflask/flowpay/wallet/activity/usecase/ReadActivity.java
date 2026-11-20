package io.github.technoflask.flowpay.wallet.activity.usecase;

import io.github.technoflask.flowpay.wallet.activity.domain.ActivityFilter;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPage;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivitySource;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.persistence.WalletRepository;
import io.github.technoflask.flowpay.wallet.wallet.usecase.exception.WalletNotProvisionedException;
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

    private final WalletRepository wallets;
    private final List<ActivitySource> sources;

    /**
     * @param filter what to include beyond the default
     * @param before the previous page's {@link ActivityPage#next()}, or null for the newest
     * @param limit how many items at most, positive (the API bounds it)
     * @throws WalletNotProvisionedException if the Customer has no Wallet yet
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ActivityPage page(
            UUID customerId, ActivityFilter filter, @Nullable ActivityPosition before, int limit) {
        Wallet wallet =
                wallets.findByCustomer(customerId).orElseThrow(WalletNotProvisionedException::new);
        List<List<ActivityItem>> fromEachSource =
                sources.stream()
                        .map(
                                source ->
                                        source.page(
                                                wallet.id(),
                                                filter,
                                                before,
                                                ActivityPage.fetchSize(limit)))
                        .toList();
        return ActivityPage.merge(fromEachSource, limit);
    }
}
