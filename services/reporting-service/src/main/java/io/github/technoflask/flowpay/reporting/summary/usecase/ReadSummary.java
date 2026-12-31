package io.github.technoflask.flowpay.reporting.summary.usecase;

import io.github.technoflask.flowpay.platform.Authorizer;
import io.github.technoflask.flowpay.platform.authz.Action;
import io.github.technoflask.flowpay.platform.authz.SummaryResource;
import io.github.technoflask.flowpay.reporting.flow.domain.Flow;
import io.github.technoflask.flowpay.reporting.flow.usecase.ReadFlowTotals;
import io.github.technoflask.flowpay.reporting.shared.CurrencyTotal;
import io.github.technoflask.flowpay.reporting.stock.usecase.ReadStockTotals;
import io.github.technoflask.flowpay.reporting.summary.domain.DaySummary;
import io.github.technoflask.flowpay.reporting.summary.domain.Summary;
import io.github.technoflask.flowpay.reporting.summary.domain.SummaryRange;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The admin summary (issue #69): one small read per metric, each through the module owning its
 * table (ADR-0005). Today comes from the service's clock, not the database's, so tests can set it.
 *
 * <p>The reads share one {@code REPEATABLE READ} transaction, so Postgres gives them one snapshot:
 * a dispute moving from OPEN to WON between two reads is counted once, not twice or never. Reads in
 * Postgres lock no rows, so this blocks no writer.
 *
 * <p>Only {@code admin} may read it, checked here as well as on the path, and each read leaves an
 * audit record (ADR-0010).
 */
@Service
@RequiredArgsConstructor
public class ReadSummary {

    private final ReadFlowTotals flows;
    private final ReadStockTotals stocks;
    private final Clock clock;
    private final Authorizer authorizer;

    /**
     * @param days how many days, today included: 1 to {@value SummaryRange#MAX_DAYS}
     * @throws io.github.technoflask.flowpay.platform.authz.PolicyDeniedException if the caller
     *     isn't {@code admin}
     * @throws IllegalArgumentException for any other number of days
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Summary read(int days) {
        authorizer.enforce(Action.VIEW_SUMMARY, new SummaryResource());
        SummaryRange range = SummaryRange.endingAt(clock.instant(), days);
        Map<LocalDate, List<CurrencyTotal>> payIns =
                flows.perDay(Flow.FUNDING, range.from(), range.until());
        Map<LocalDate, List<CurrencyTotal>> transfers =
                flows.perDay(Flow.TRANSFER, range.from(), range.until());
        List<DaySummary> perDay =
                range.dates().stream()
                        .map(
                                day ->
                                        new DaySummary(
                                                day,
                                                payIns.getOrDefault(day, List.of()),
                                                transfers.getOrDefault(day, List.of()),
                                                range.isPartial(day)))
                        .toList();
        return new Summary(
                perDay,
                stocks.wallets(),
                stocks.walletsSince(range.monthStart()),
                stocks.disputes());
    }
}
