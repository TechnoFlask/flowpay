package io.github.technoflask.flowpay.reporting.summary.api.dto;

import io.github.technoflask.flowpay.reporting.shared.CurrencyTotal;
import io.github.technoflask.flowpay.reporting.stock.domain.DisputeStatus;
import io.github.technoflask.flowpay.reporting.summary.domain.DaySummary;
import io.github.technoflask.flowpay.reporting.summary.domain.Summary;
import java.time.LocalDate;
import java.util.List;

/**
 * The admin summary: totals and counts only, never a row, an id or anything about a Customer
 * (ADR-0014). Every sum is a list with one {@link Total} per currency, since sums in different
 * currencies can't be added; where nothing happened the list is empty, as a zero would need a
 * currency.
 *
 * @param days every day of the range, oldest first, including days when nothing happened
 * @param now the counts as they are now, not per day
 */
public record SummaryResponse(List<Day> days, Now now) {

    public static SummaryResponse of(Summary summary) {
        return new SummaryResponse(
                summary.days().stream().map(Day::of).toList(),
                new Now(
                        summary.wallets(),
                        summary.walletsThisMonth(),
                        new Disputes(
                                Total.of(summary.disputesAt(DisputeStatus.OPEN)),
                                Total.of(summary.disputesAt(DisputeStatus.WON)),
                                Total.of(summary.disputesAt(DisputeStatus.LOST)))));
    }

    /**
     * @param day the India calendar day, {@code 2026-11-26}
     * @param payIns Fundings that completed: money arriving from outside
     * @param transfers Transfers that completed between Wallets
     * @param partial true on today only: its totals still grow
     */
    public record Day(LocalDate day, List<Total> payIns, List<Total> transfers, boolean partial) {

        static Day of(DaySummary day) {
            return new Day(
                    day.day(), Total.of(day.payIns()), Total.of(day.transfers()), day.partial());
        }
    }

    /**
     * @param wallets every Wallet provisioned so far
     * @param walletsThisMonth those provisioned since the India month began
     */
    public record Now(long wallets, long walletsThisMonth, Disputes disputes) {}

    /**
     * Each dispute counted once, at the furthest status it reached: an open one, then its outcome.
     */
    public record Disputes(List<Total> open, List<Total> won, List<Total> lost) {}

    /**
     * @param sum ADR-0004's plain decimal string, never a JSON number: {@code "1500.00"}
     * @param count how many pay-ins, Transfers or disputes the sum adds up
     */
    public record Total(String currency, String sum, long count) {

        static List<Total> of(List<CurrencyTotal> totals) {
            return totals.stream()
                    .map(
                            total ->
                                    new Total(
                                            total.currency(),
                                            total.sum().toPlainString(),
                                            total.count()))
                    .toList();
        }
    }
}
