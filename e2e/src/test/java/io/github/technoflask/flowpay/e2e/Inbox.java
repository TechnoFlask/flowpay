package io.github.technoflask.flowpay.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.technoflask.flowpay.e2e.Customers.Customer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/** A Customer's Inbox on notification-service. */
final class Inbox {

    /** How long an event takes to notify: outbox, Debezium, Kafka, the listener. */
    private static final Duration NOTIFIED = Duration.ofSeconds(30);

    private Inbox() {}

    /** Waits until the Inbox holds exactly these Notifications, in any order. */
    static void awaitExactly(Customer customer, String... bodies) {
        await().atMost(NOTIFIED)
                .pollInterval(Duration.ofSeconds(1))
                .untilAsserted(
                        () -> assertThat(bodies(customer)).containsExactlyInAnyOrder(bodies));
    }

    private static List<String> bodies(Customer customer) {
        Http.Response inbox = Http.get(Stack.NOTIFICATION + "/v1/notifications", customer.token());
        assertThat(inbox.status()).isEqualTo(200);
        List<String> bodies = new ArrayList<>();
        for (JsonNode notification : inbox.body().get("items")) {
            bodies.add(notification.get("body").asString());
        }
        return bodies;
    }
}
