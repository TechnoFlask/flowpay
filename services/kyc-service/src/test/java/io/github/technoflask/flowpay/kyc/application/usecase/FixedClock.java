package io.github.technoflask.flowpay.kyc.application.usecase;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Pins the service's clock for the use-case and API tests. 20:00 UTC is already the next day in
 * India, so an age counted on the UTC date would be off by one day. The nanoseconds are finer than
 * a timestamp column keeps.
 */
@TestConfiguration
public class FixedClock {

    public static final Instant NOW = Instant.parse("2026-11-09T20:00:00.123456789Z");

    /**
     * NOW as Postgres stores it. Rows written by the tests use it, so the times read back match
     * exactly instead of being rounded.
     */
    public static final Instant NOW_MICROS = Instant.parse("2026-11-09T20:00:00.123456Z");

    @Bean
    @Primary
    Clock fixedClock() {
        return Clock.fixed(NOW, ZoneOffset.UTC);
    }
}
