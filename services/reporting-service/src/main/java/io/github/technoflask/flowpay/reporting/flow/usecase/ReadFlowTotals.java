package io.github.technoflask.flowpay.reporting.flow.usecase;

import io.github.technoflask.flowpay.reporting.flow.domain.Flow;
import io.github.technoflask.flowpay.reporting.flow.persistence.FlowFactRepository;
import io.github.technoflask.flowpay.reporting.shared.CurrencyTotal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * The flow module's read for other modules (ADR-0005): they reach the facts through here, never
 * through its repository. Opens no transaction of its own, so a caller's snapshot covers it.
 */
@Service
@RequiredArgsConstructor
public class ReadFlowTotals {

    private final FlowFactRepository facts;

    /**
     * The flow's facts from {@code from} up to {@code until}, summed per India day and currency. A
     * day or currency with no facts has no entry.
     *
     * @return per day in order, its totals in currency order
     */
    public Map<LocalDate, List<CurrencyTotal>> perDay(Flow flow, Instant from, Instant until) {
        return facts.totalsPerDay(flow, from, until);
    }
}
