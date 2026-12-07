package io.github.technoflask.flowpay.wallet.transfer.protocol;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.limit.domain.WindowTotals;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferStatus;
import io.github.technoflask.flowpay.wallet.transfer.persistence.TransferRepository;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Transfer's answer to {@link WindowTotals}: the sum of a Wallet's Completed Transfers decided
 * after {@code since}. Only Completed ones count: a Declined Transfer moved no money. See {@link
 * WindowTotals} for why there is no upper bound and when the result is safe to decide on.
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class TransferWindowTotals implements WindowTotals {

    private static final TransferStatus COUNTS_TOWARDS_THE_LIMIT = TransferStatus.COMPLETED;

    private final TransferRepository transfers;

    @Override
    public Money outflowSince(UUID walletId, Instant since, Currency currency) {
        return transfers.sumSentSince(walletId, COUNTS_TOWARDS_THE_LIMIT, since, currency);
    }

    @Override
    public Money inflowSince(UUID walletId, Instant since, Currency currency) {
        return transfers.sumReceivedSince(walletId, COUNTS_TOWARDS_THE_LIMIT, since, currency);
    }
}
