package io.github.technoflask.flowpay.wallet;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.temporal.worker.WorkerFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;

/**
 * Temporal down when wallet-service starts: it starts anyway, since Transfers, balances and
 * Activity don't need it. Nothing listens on port 1.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.temporal.test-server.enabled=false",
            "spring.temporal.connection.target=127.0.0.1:1"
        })
class StartWithoutTemporalTest {

    @LocalServerPort private int port;

    @Autowired private WorkerFactory workers;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
    }

    @Test
    void theServiceIsUpWithoutItsWorker() {
        String health =
                RestClient.create("http://localhost:" + port)
                        .get()
                        .uri("/actuator/health")
                        .retrieve()
                        .body(String.class);

        assertThat(health).contains("\"status\":\"UP\"");
        assertThat(workers.isStarted()).isFalse();
    }
}
