package io.github.technoflask.flowpay.wallet.wallet.usecase;

import io.github.technoflask.flowpay.wallet.ledger.domain.MonthTotals;
import io.github.technoflask.flowpay.wallet.ledger.protocol.ReadLedger;
import io.github.technoflask.flowpay.wallet.wallet.protocol.FindWallet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What came in and went out of the caller's Wallet, month by month: how the balance came about.
 * From the Ledger, so a month can differ from its Activity by a top-up that was opened before
 * midnight and paid after it: Activity keeps the instant it was opened, the Ledger the one it was
 * paid.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ReadMonthTotals {

    private final FindWallet wallets;
    private final ReadLedger ledger;

    /**
     * Newest first, without the months in which nothing moved. Empty until the Wallet has been
     * provisioned.
     */
    @Transactional(readOnly = true)
    public Optional<List<MonthTotals>> forCustomer(UUID customerId) {
        return wallets.ofCustomer(customerId).map(wallet -> ledger.monthTotals(wallet.id()));
    }
}
