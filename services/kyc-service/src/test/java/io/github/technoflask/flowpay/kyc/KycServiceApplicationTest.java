package io.github.technoflask.flowpay.kyc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;
import io.github.resilience4j.timelimiter.TimeLimiterRegistry;
import io.github.technoflask.flowpay.kyc.application.registry.IdentityRegistryUnavailableException;
import io.github.technoflask.flowpay.kyc.application.registry.ResilientIdentityRegistry;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class KycServiceApplicationTest {

    @LocalServerPort private int port;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "kyc");
    }

    @Test
    void healthEndpointReportsUp() {
        String body =
                RestClient.create("http://localhost:" + port)
                        .get()
                        .uri("/actuator/health")
                        .retrieve()
                        .body(String.class);

        assertThat(body).contains("\"status\":\"UP\"");
    }

    /** The starter reads application.yml; a typo there would go unnoticed otherwise. */
    @Test
    void theIdentityRegistryGetsItsTimeoutAndRetryFromTheConfiguration(
            @Autowired RetryRegistry retries, @Autowired TimeLimiterRegistry timeLimiters) {
        RetryConfig retry = retries.retry(ResilientIdentityRegistry.NAME).getRetryConfig();
        assertThat(retry.getMaxAttempts()).isEqualTo(3);
        assertThat(retry.getIntervalBiFunction().apply(1, null)).isEqualTo(200L);
        assertThat(retry.getIntervalBiFunction().apply(2, null)).isEqualTo(400L);
        assertThat(
                        retry.getExceptionPredicate()
                                .test(new IdentityRegistryUnavailableException("x")))
                .isTrue();
        assertThat(retry.getExceptionPredicate().test(new IllegalStateException("x"))).isFalse();

        TimeLimiterConfig timeLimiter =
                timeLimiters.timeLimiter(ResilientIdentityRegistry.NAME).getTimeLimiterConfig();
        assertThat(timeLimiter.getTimeoutDuration()).isEqualTo(Duration.ofSeconds(2));
        assertThat(timeLimiter.shouldCancelRunningFuture()).isTrue();
    }
}
