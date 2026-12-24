package io.github.technoflask.flowpay.payment.reconciliation.metrics;

import io.github.technoflask.flowpay.payment.reconciliation.ReconciliationProperties;
import io.github.technoflask.flowpay.payment.reconciliation.persistence.ReconciliationRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The dead man's switch (S-24.7): a gauge of how many days ago the newest finished reconciliation
 * day was. A failing run alerts by itself; a run that never starts (a deleted Schedule, a broken
 * deploy) can't, so something outside the job watches this number. 1 is normal (yesterday was
 * checked); an alert rule fires above 2. NaN until the first run finishes.
 */
@Component
@RequiredArgsConstructor
class DeadMansSwitch implements MeterBinder {

    static final String METRIC = "flowpay.reconciliation.days.since.finished";

    private final ReconciliationRepository runs;
    private final ReconciliationProperties properties;
    private final Clock clock;

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder(METRIC, this, DeadMansSwitch::daysSinceFinished)
                .description("Days since the newest day the Stripe reconciliation finished")
                .baseUnit("days")
                .register(registry);
    }

    double daysSinceFinished() {
        LocalDate today = LocalDate.now(clock.withZone(properties.zone()));
        return runs.newestFinishedDay()
                .map(day -> (double) ChronoUnit.DAYS.between(day, today))
                .orElse(Double.NaN);
    }
}
