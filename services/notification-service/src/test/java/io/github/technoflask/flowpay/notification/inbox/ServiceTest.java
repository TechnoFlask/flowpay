package io.github.technoflask.flowpay.notification.inbox;

import io.github.technoflask.flowpay.platform.testing.ServiceKafka;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The service against the notification database and Kafka, both laid out like compose's. Test
 * classes that add nothing to it share one application context; one that adds a bean gets its own
 * ({@code TransferTraceTest}).
 */
@SpringBootTest(
        properties = {
            "flowpay.kafka.retry.initial-interval=50ms",
            "flowpay.kafka.retry.max-interval=100ms"
        })
@AutoConfigureMockMvc
public abstract class ServiceTest {

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "notification");
        ServiceKafka.register(registry);
    }
}
