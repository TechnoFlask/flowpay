package io.github.technoflask.flowpay.reporting.summary.domain;

import io.github.technoflask.flowpay.reporting.CurrencyTotal;
import io.github.technoflask.flowpay.reporting.stock.domain.DisputeStatus;
import java.util.List;
import java.util.Map;

/**
 * What the admin summary shows, read as one snapshot: the range's days, then the counts now.
 *
 * @param days every day of the range, oldest first
 * @param wallets how many Wallets were provisioned
 * @param disputes the disputed amounts per status; a status with no dispute has no entry
 */
public record Summary(
        List<DaySummary> days, long wallets, Map<DisputeStatus, List<CurrencyTotal>> disputes) {

    public Summary {
        days = List.copyOf(days);
        disputes = Map.copyOf(disputes);
    }

    /** The status's totals; empty if no dispute is at it. */
    public List<CurrencyTotal> disputesAt(DisputeStatus status) {
        return disputes.getOrDefault(status, List.of());
    }
}
