package io.github.technoflask.flowpay.payment.reconciliation.domain;

import static io.github.technoflask.flowpay.payment.reconciliation.domain.ReconciliationFixtures.inr;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

/** An Indian calendar day as UTC instants (S-24.8), and amounts in minor units (S-24.5). */
class DayWindowTest {

    @Test
    void anIndianDayStartsAndEndsAtIndianMidnight() {
        DayWindow window = DayWindow.of(LocalDate.parse("2026-11-23"), ZoneId.of("Asia/Kolkata"));

        assertThat(window.from()).isEqualTo(Instant.parse("2026-11-22T18:30:00Z"));
        assertThat(window.to()).isEqualTo(Instant.parse("2026-11-23T18:30:00Z"));
    }

    @Test
    void anAmountMatchesInItsCurrencysMinorUnits() {
        assertThat(new ProviderAmount(50_000, "inr").matches(inr("500.00"))).isTrue();
        assertThat(new ProviderAmount(50_000, "inr").matches(inr("500"))).isTrue();
        assertThat(new ProviderAmount(50_001, "inr").matches(inr("500.00"))).isFalse();
        assertThat(new ProviderAmount(50_000, "usd").matches(inr("500.00"))).isFalse();
    }
}
