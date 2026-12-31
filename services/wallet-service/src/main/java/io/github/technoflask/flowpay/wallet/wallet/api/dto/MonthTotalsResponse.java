package io.github.technoflask.flowpay.wallet.wallet.api.dto;

import io.github.technoflask.flowpay.wallet.ledger.domain.MonthTotals;
import io.github.technoflask.flowpay.wallet.shared.api.MoneyResponse;
import java.util.List;

/**
 * One month of the caller's money.
 *
 * @param month {@code 2026-12}, by India's clock
 * @param in what came in, never negative
 * @param out what went out, never negative either
 * @param net in minus out, so negative when more went out; the net of every month adds up to the
 *     Main Balance
 */
public record MonthTotalsResponse(
        String month, MoneyResponse in, MoneyResponse out, MoneyResponse net) {

    static MonthTotalsResponse of(MonthTotals totals) {
        return new MonthTotalsResponse(
                totals.month().toString(),
                MoneyResponse.of(totals.in()),
                MoneyResponse.of(totals.out()),
                MoneyResponse.of(totals.net()));
    }

    /**
     * @param months newest first; a month in which nothing moved is left out
     */
    public record Months(List<MonthTotalsResponse> months) {

        public static Months of(List<MonthTotals> months) {
            return new Months(months.stream().map(MonthTotalsResponse::of).toList());
        }
    }
}
