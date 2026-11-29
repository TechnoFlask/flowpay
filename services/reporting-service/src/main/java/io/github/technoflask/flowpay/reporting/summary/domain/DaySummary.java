package io.github.technoflask.flowpay.reporting.summary.domain;

import io.github.technoflask.flowpay.reporting.shared.CurrencyTotal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * One India day's pay-ins and Transfers, one total per currency. A day when nothing happened has
 * empty lists.
 *
 * @param partial true on today only, whose totals still grow
 */
public record DaySummary(
        LocalDate day, List<CurrencyTotal> payIns, List<CurrencyTotal> transfers, boolean partial) {

    public DaySummary {
        Objects.requireNonNull(day, "day");
        payIns = List.copyOf(payIns);
        transfers = List.copyOf(transfers);
    }
}
