package io.github.technoflask.flowpay.wallet.ledger.metrics;

import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerDiscrepancyKind;
import io.github.technoflask.flowpay.wallet.ledger.persistence.LedgerDiscrepancyRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Publishes how many ledger discrepancies are open, one gauge per kind, for the alert: anything
 * above zero means the ledger disagrees with itself and a human must look. Read from the table at
 * each scrape, so it falls back to zero only once someone resolves the rows.
 *
 * <p>A gauge is {@code NaN} while the count can't be read.
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public class LedgerDiscrepancyMetrics implements MeterBinder {

    static final String METRIC = "flowpay.ledger.discrepancies.open";

    private final LedgerDiscrepancyRepository discrepancies;

    @Override
    public void bindTo(MeterRegistry registry) {
        for (LedgerDiscrepancyKind kind : LedgerDiscrepancyKind.values()) {
            Gauge.builder(METRIC, () -> open(kind))
                    .description("Ledger discrepancies found by reconciliation and not resolved")
                    .tag("kind", kind.name())
                    .register(registry);
        }
    }

    private double open(LedgerDiscrepancyKind kind) {
        try {
            return discrepancies.countOpen(kind);
        } catch (RuntimeException e) {
            log.warn("Could not count open {} discrepancies", kind, e);
            return Double.NaN;
        }
    }
}
