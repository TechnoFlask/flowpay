package io.github.technoflask.flowpay.reporting.stock.usecase;

import io.github.technoflask.flowpay.reporting.shared.CurrencyTotal;
import io.github.technoflask.flowpay.reporting.stock.domain.DisputeStatus;
import io.github.technoflask.flowpay.reporting.stock.persistence.DisputeRepository;
import io.github.technoflask.flowpay.reporting.stock.persistence.WalletRepository;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * The stock module's reads for other modules (ADR-0005): they reach the counts through here, never
 * through its repositories. Opens no transaction of its own, so a caller's snapshot covers both.
 */
@Service
@RequiredArgsConstructor
public class ReadStockTotals {

    private final WalletRepository wallets;
    private final DisputeRepository disputes;

    /** How many Wallets were provisioned. */
    public long wallets() {
        return wallets.count();
    }

    /** How many Wallets were provisioned on that India day or later. */
    public long walletsSince(LocalDate day) {
        return wallets.countSince(day);
    }

    /**
     * The disputed amounts summed per status and currency; a status or currency with no dispute has
     * no entry.
     *
     * @return per status, in {@link DisputeStatus}'s order, its totals in currency order
     */
    public Map<DisputeStatus, List<CurrencyTotal>> disputes() {
        return disputes.totalsPerStatus();
    }
}
