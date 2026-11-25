package io.github.technoflask.flowpay.payment.topup.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * The payment window's bounds (S-25.5): a bad value stops the service from starting, because a
 * window too short cancels real payments while Customers are still paying.
 */
class PaymentWindowConfigurationTest {

    private final ApplicationContextRunner context =
            new ApplicationContextRunner().withUserConfiguration(PaymentWindowConfiguration.class);

    @Test
    void theDefaultIsFiveMinutes() {
        context.run(
                started ->
                        assertThat(started.getBean(PaymentWindow.class).value())
                                .isEqualTo(Duration.ofMinutes(5)));
    }

    @Test
    void aShortWindowStartsInTheLocalAndE2eProfiles() {
        for (String profile : new String[] {"local", "e2e"}) {
            context.withPropertyValues(
                            "spring.profiles.active=" + profile,
                            "flowpay.top-ups.payment-window=15s")
                    .run(
                            started ->
                                    assertThat(started.getBean(PaymentWindow.class).value())
                                            .isEqualTo(Duration.ofSeconds(15)));
        }
    }

    @Test
    void aShortWindowRefusesToStartAnywhereElse() {
        context.withPropertyValues(
                        "spring.profiles.active=docker", "flowpay.top-ups.payment-window=4m")
                .run(
                        started ->
                                assertThat(started)
                                        .getFailure()
                                        .rootCause()
                                        .hasMessageContaining("only in the local and e2e"));
    }

    @Test
    void underTheFloorRefusesToStartEvenLocally() {
        context.withPropertyValues(
                        "spring.profiles.active=local", "flowpay.top-ups.payment-window=5s")
                .run(
                        started ->
                                assertThat(started)
                                        .getFailure()
                                        .rootCause()
                                        .hasMessageContaining("under the floor"));
    }

    @Test
    void longerThanTheDefaultIsAllowedEverywhere() {
        context.withPropertyValues("flowpay.top-ups.payment-window=10m")
                .run(
                        started ->
                                assertThat(started.getBean(PaymentWindow.class).value())
                                        .isEqualTo(Duration.ofMinutes(10)));
    }
}
