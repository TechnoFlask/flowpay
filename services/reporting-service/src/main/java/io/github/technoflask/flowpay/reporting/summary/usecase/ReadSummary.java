package io.github.technoflask.flowpay.reporting.summary.usecase;

import io.github.technoflask.flowpay.reporting.CurrencyTotal;
import io.github.technoflask.flowpay.reporting.flow.domain.Flow;
import io.github.technoflask.flowpay.reporting.flow.persistence.FlowFactRepository;
import io.github.technoflask.flowpay.reporting.stock.persistence.DisputeRepository;
import io.github.technoflask.flowpay.reporting.stock.persistence.WalletRepository;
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
 * The admin summary (issue #69): one small read per metric, each by the repository owning its
 * table. Today comes from the service's clock, not the database's, so tests can set it.
 *
 * <p>The reads share one {@code REPEATABLE READ} transaction, so Postgres gives them one snapshot:
 * a dispute moving from OPEN to WON between two reads is counted once, not twice or never. Reads in
 * Postgres lock no rows, so this blocks no writer.
 */
@Service
@RequiredArgsConstructor
public class ReadSummary {

    private final FlowFactRepository flowFacts;
    private final WalletRepository wallets;
    private final DisputeRepository disputes;
    private final Clock clock;

    /**
     * @param days how many days, today included: 1 to {@value SummaryRange#MAX_DAYS}
     * @throws IllegalArgumentException for any other number of days
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Summary read(int days) {
        SummaryRange range = SummaryRange.endingAt(clock.instant(), days);
        Map<LocalDate, List<CurrencyTotal>> payIns =
                flowFacts.totalsPerDay(Flow.FUNDING, range.from(), range.until());
        Map<LocalDate, List<CurrencyTotal>> transfers =
                flowFacts.totalsPerDay(Flow.TRANSFER, range.from(), range.until());
        List<DaySummary> perDay =
                range.dates().stream()
                        .map(
                                day ->
                                        new DaySummary(
                                                day,
                                                payIns.getOrDefault(day, List.of()),
                                                transfers.getOrDefault(day, List.of()),
                                                day.equals(range.today())))
                        .toList();
        return new Summary(perDay, wallets.count(), disputes.totalsPerStatus());
    }
}
