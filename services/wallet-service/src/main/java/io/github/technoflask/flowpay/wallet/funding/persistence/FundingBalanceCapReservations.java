package io.github.technoflask.flowpay.wallet.funding.persistence;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.limit.domain.BalanceCapReservations;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/**
 * Funding's answer to {@link BalanceCapReservations}: the Wallet's Pending Fundings. A Completed
 * Funding is already held; a Declined or Cancelled one will never arrive.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class FundingBalanceCapReservations implements BalanceCapReservations {

    private final FundingRepository fundings;

    @Override
    public Money reservedFor(UUID walletId, Currency currency) {
        return fundings.pendingTotal(walletId, currency);
    }
}
