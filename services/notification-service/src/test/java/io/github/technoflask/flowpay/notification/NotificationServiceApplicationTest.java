package io.github.technoflask.flowpay.notification;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.platform.testing.ServiceKafka;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class NotificationServiceApplicationTest {

    @LocalServerPort private int port;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "notification");
        ServiceKafka.register(registry);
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
}
