package io.github.technoflask.flowpay.payment.reconciliation.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.payment.reconciliation.ReconciliationProperties;
import io.github.technoflask.flowpay.payment.reconciliation.domain.Look;
import io.github.technoflask.flowpay.payment.reconciliation.persistence.ReconciliationRepository;
import io.github.technoflask.flowpay.platform.ids.UuidV7;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The dead man's switch (S-24.7): days since the newest finished day, in the configured zone. An
 * unfinished run doesn't count: only a day compared to the end proves the check is alive.
 */
@SpringBootTest
class DeadMansSwitchTest {

    /** Stopped, so midnight can't pass between writing the runs and counting the days. */
    private static final Clock CLOCK = Clock.fixed(Instant.now(), ZoneOffset.UTC);

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "payment");
    }

    @Autowired private ReconciliationRepository runs;
    @Autowired private ReconciliationProperties properties;
    @Autowired private MeterRegistry registry;

    @Test
    void countsTheDaysSinceTheNewestFinishedDay() {
        LocalDate today = LocalDate.now(CLOCK.withZone(properties.zone()));
        UUID finished = UuidV7.generate();
        runs.insertRun(finished, today.minusDays(1), Look.FIRST, Timestamps.now(CLOCK));
        runs.finishRun(finished, Timestamps.now(CLOCK), 0, 0, 0);
        runs.insertRun(UuidV7.generate(), today, Look.FIRST, Timestamps.now(CLOCK));

        assertThat(new DeadMansSwitch(runs, properties, CLOCK).daysSinceFinished()).isEqualTo(1.0);
        // The service's own gauge is there, and counts from the same rows.
        assertThat(registry.get(DeadMansSwitch.METRIC).gauge().value()).isBetween(1.0, 2.0);
    }
}
