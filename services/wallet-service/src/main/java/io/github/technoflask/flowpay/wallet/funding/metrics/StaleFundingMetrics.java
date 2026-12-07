package io.github.technoflask.flowpay.wallet.funding.metrics;

import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.persistence.FundingRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.time.Clock;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Publishes how many Fundings are stale ({@link Funding#isStale}), for the alert. A stale Funding
 * holds Funding Limit and Balance Cap headroom until an operator checks Stripe and cancels it over
 * the ops endpoint. Nothing expires it on its own: if the card was charged after all, a silent
 * cancel would hide money with no Funding behind it.
 *
 * <p>Read from the table at each scrape; {@code NaN} while the count can't be read.
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public class StaleFundingMetrics implements MeterBinder {

    static final String METRIC = "flowpay.funding.pending.stale";

    private final FundingRepository fundings;
    private final Clock clock;

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder(METRIC, this::stale)
                .description("Fundings still Pending more than an hour after opening")
                .register(registry);
    }

    double stale() {
        try {
            return fundings.countPendingOpenedBefore(clock.instant().minus(Funding.STALE_AFTER));
        } catch (RuntimeException e) {
            log.warn("Could not count stale Pending Fundings", e);
            return Double.NaN;
        }
    }
}
