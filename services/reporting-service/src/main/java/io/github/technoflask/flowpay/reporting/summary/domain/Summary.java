package io.github.technoflask.flowpay.reporting.summary.domain;

import io.github.technoflask.flowpay.reporting.shared.CurrencyTotal;
import io.github.technoflask.flowpay.reporting.stock.domain.DisputeStatus;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * What the admin summary shows, read as one snapshot: the range's days, then the counts now.
 *
 * @param days every day of the range, oldest first
 * @param wallets how many Wallets were provisioned
 * @param walletsThisMonth how many of them in the India month it is now
 * @param disputes the disputed amounts per status, in {@link DisputeStatus}'s order; a status with
 *     no dispute has no entry
 */
public record Summary(
        List<DaySummary> days,
        long wallets,
        long walletsThisMonth,
        Map<DisputeStatus, List<CurrencyTotal>> disputes) {

    public Summary {
        days = List.copyOf(days);
        // Built empty, then filled: new EnumMap<>(map) refuses an empty map that isn't one.
        Map<DisputeStatus, List<CurrencyTotal>> perStatus = new EnumMap<>(DisputeStatus.class);
        disputes.forEach((status, totals) -> perStatus.put(status, List.copyOf(totals)));
        disputes = Collections.unmodifiableMap(perStatus);
    }

    /** The status's totals; empty if no dispute is at it. */
    public List<CurrencyTotal> disputesAt(DisputeStatus status) {
        return disputes.getOrDefault(status, List.of());
    }
}
