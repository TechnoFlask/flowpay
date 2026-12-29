package io.github.technoflask.flowpay.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.technoflask.flowpay.platform.temporal.StuckActivityAlerts;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.temporal.client.WorkflowClient;
import io.temporal.worker.WorkerFactory;
import io.temporal.worker.WorkerFactoryOptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class WalletServiceApplicationTest {

    @LocalServerPort private int port;

    @Autowired private WorkflowClient workflowClient;
    @Autowired private WorkerFactory workers;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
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

    @Test
    void temporalClientUsesTheDefaultNamespace() {
        assertThat(workflowClient.getOptions().getNamespace()).isEqualTo("default");
    }

    /** Ours to start, since the starter's own way is switched off. */
    @Test
    void theTemporalWorkerStarts() {
        await().until(workers::isStarted);
    }

    /** The platform's bean reaches the workers Temporal's auto-configuration makes. */
    @Test
    void stuckActivitiesAlertOnThisServicesWorkers() {
        WorkerFactoryOptions options =
                (WorkerFactoryOptions) ReflectionTestUtils.getField(workers, "factoryOptions");

        assertThat(options.getWorkerInterceptors())
                .hasAtLeastOneElementOfType(StuckActivityAlerts.class);
    }
}
