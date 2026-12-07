package io.github.technoflask.flowpay.wallet.funding.protocol;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingStatus;
import io.github.technoflask.flowpay.wallet.funding.persistence.FundingRepository;
import io.github.technoflask.flowpay.wallet.limit.domain.BalanceCapReservations;
import io.github.technoflask.flowpay.wallet.limit.domain.FundingWindowTotals;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Funding's answers to what Limit asks of it. Which statuses count is a business meaning, so it is
 * stated here, once, for the Limits display, Open Funding and the Transfer checks alike.
 *
 * <ul>
 *   <li>{@link BalanceCapReservations}: the Wallet's Pending Fundings. A Completed Funding is
 *       already held; a Declined or Cancelled one will never arrive.
 *   <li>{@link FundingWindowTotals}: its Pending and Completed Fundings opened in the window.
 *       Pending ones are reservations, so they count until they settle.
 * </ul>
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class FundingLimitTotals implements BalanceCapReservations, FundingWindowTotals {

    private static final Set<FundingStatus> COUNT_TOWARDS_THE_LIMIT =
            Set.of(FundingStatus.PENDING, FundingStatus.COMPLETED);

    private final FundingRepository fundings;

    @Override
    public Money reservedFor(UUID walletId, Currency currency) {
        return fundings.pendingTotal(walletId, currency);
    }

    @Override
    public Money fundedSince(UUID walletId, Instant since, Currency currency) {
        return fundings.sumCreatedSince(walletId, COUNT_TOWARDS_THE_LIMIT, since, currency);
    }
}
