package io.github.technoflask.flowpay.wallet.funding.persistence;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.limit.domain.BalanceCapReservations;
import io.github.technoflask.flowpay.wallet.limit.domain.FundingWindowTotals;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/**
 * Funding's answers to what Limit asks of it (I-15.9): which statuses count stays here.
 *
 * <ul>
 *   <li>{@link BalanceCapReservations}: the Wallet's Pending Fundings. A Completed Funding is
 *       already held; a Declined or Cancelled one will never arrive.
 *   <li>{@link FundingWindowTotals}: its Pending and Completed Fundings opened in the window, the
 *       same sum Open Funding decides on (S-18.1).
 * </ul>
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class FundingLimitTotals implements BalanceCapReservations, FundingWindowTotals {

    private final FundingRepository fundings;

    @Override
    public Money reservedFor(UUID walletId, Currency currency) {
        return fundings.pendingTotal(walletId, currency);
    }

    @Override
    public Money fundedSince(UUID walletId, Instant since, Currency currency) {
        return fundings.pendingOrCompletedSince(walletId, since, currency);
    }
}
