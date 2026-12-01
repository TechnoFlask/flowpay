package io.github.technoflask.flowpay.reporting;

import io.github.technoflask.flowpay.platform.testing.ServiceKafka;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.testing.TestTokens;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The service against the reporting database and Kafka, both laid out like compose's, with tokens
 * signed by {@link #tokens}, and the service's clock replaced by a {@link TestClock}. Test classes
 * that add nothing to it share one application context; one that adds a bean or a spy gets its own
 * ({@code AdminGateTest}, {@code ReadSummaryTest}).
 */
@SpringBootTest(
        properties = {
            "flowpay.kafka.retry.initial-interval=50ms",
            "flowpay.kafka.retry.max-interval=100ms"
        })
@AutoConfigureMockMvc
@Import(TestClock.Config.class)
public abstract class ServiceTest {

    protected static final TestTokens tokens = new TestTokens();

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "reporting");
        ServiceKafka.register(registry);
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", tokens::issuer);
    }
}
