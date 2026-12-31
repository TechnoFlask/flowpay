package io.github.technoflask.flowpay.notification.live;

import static io.github.technoflask.flowpay.notification.inbox.domain.NotificationType.FUNDING_COMPLETED;
import static io.github.technoflask.flowpay.notification.inbox.domain.NotificationType.KYC_VERIFIED;
import static io.github.technoflask.flowpay.notification.inbox.domain.NotificationType.TRANSFER_RECEIVED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.technoflask.flowpay.notification.inbox.Events;
import io.github.technoflask.flowpay.notification.inbox.ServiceTest;
import io.github.technoflask.flowpay.notification.inbox.domain.NewNotification;
import io.github.technoflask.flowpay.notification.inbox.domain.NotificationType;
import io.github.technoflask.flowpay.notification.inbox.usecase.NotifyCustomer;
import io.github.technoflask.flowpay.platform.testing.TestTokens;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Real connections to {@code GET /v1/events}, one per browser tab. Notifications are added the way
 * the listeners do, in a transaction, but without Kafka: other test classes' contexts share its
 * consumer groups, and an event could go to one of those.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.kafka.listener.auto-startup=false")
@Timeout(30)
class LiveEventsTest extends ServiceTest {

    private static final TestTokens tokens = new TestTokens();

    @LocalServerPort private int port;
    @Autowired private EventStreams streams;
    @Autowired private NotifyCustomer notifyCustomer;
    @Autowired private TransactionTemplate transaction;

    private final UUID casey = UUID.randomUUID();

    @DynamicPropertySource
    static void realm(DynamicPropertyRegistry registry) {
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", tokens::issuer);
    }

    @AfterEach
    void closeStreams() {
        streams.closeAll();
        await().until(() -> streams.count() == 0);
    }

    @Test
    void anEventReachesAllTabsOfItsCustomerAndNobodyElses() throws Exception {
        UUID olive = UUID.randomUUID();
        Tab phone = open(casey);
        Tab laptop = open(casey);
        Tab other = open(olive);

        commit(casey, UUID.randomUUID(), FUNDING_COMPLETED);
        assertThat(phone.nextEvent()).isEqualTo("{\"type\":\"FUNDING_COMPLETED\"}");
        assertThat(laptop.nextEvent()).isEqualTo("{\"type\":\"FUNDING_COMPLETED\"}");

        commit(olive, UUID.randomUUID(), KYC_VERIFIED);
        assertThat(other.nextEvent()).isEqualTo("{\"type\":\"KYC_VERIFIED\"}");
    }

    /** Or the tab would look again, and find nothing new. */
    @Test
    void nothingIsSentBeforeTheCommit() throws Exception {
        Tab tab = open(casey);

        transaction.executeWithoutResult(
                _ -> {
                    notifyCustomer.notify(notification(casey, UUID.randomUUID(), KYC_VERIFIED));
                    // Reaches the tab first, though the Notification above came before it.
                    streams.on(new LiveEvent(casey, "SENT_MEANWHILE"));
                    assertThat(tab.nextEvent()).contains("SENT_MEANWHILE");
                });

        assertThat(tab.nextEvent()).contains("KYC_VERIFIED");
    }

    @Test
    void aNotificationThatIsRolledBackIsNeverSent() throws Exception {
        Tab tab = open(casey);

        transaction.executeWithoutResult(
                status -> {
                    notifyCustomer.notify(notification(casey, UUID.randomUUID(), KYC_VERIFIED));
                    status.setRollbackOnly();
                });
        commit(casey, UUID.randomUUID(), TRANSFER_RECEIVED);

        assertThat(tab.nextEvent()).contains("TRANSFER_RECEIVED");
    }

    @Test
    void anEventKafkaDeliversTwiceIsSentOnce() throws Exception {
        Tab tab = open(casey);
        UUID event = UUID.randomUUID();

        commit(casey, event, FUNDING_COMPLETED);
        assertThat(tab.nextEvent()).contains("FUNDING_COMPLETED");
        commit(casey, event, FUNDING_COMPLETED);
        commit(casey, UUID.randomUUID(), TRANSFER_RECEIVED);

        assertThat(tab.nextEvent()).contains("TRANSFER_RECEIVED");
    }

    @Test
    void aClosedTabIsForgottenAtAHeartbeat() throws Exception {
        Tab closed = open(casey);
        Tab open = open(casey);
        closed.close();

        await().until(
                        () -> {
                            streams.heartbeat();
                            return streams.count() == 1;
                        });

        commit(casey, UUID.randomUUID(), FUNDING_COMPLETED);
        assertThat(open.nextEvent()).contains("FUNDING_COMPLETED");
    }

    /** What a shutdown does, or it would wait for every open tab. */
    @Test
    void closingTheStreamsEndsThemProperly() throws Exception {
        Tab tab = open(casey);

        streams.closeAll();

        assertThat(tab.nextEvent()).isNull();
    }

    @Test
    void withoutATokenThereIsNoStream() throws Exception {
        HttpResponse<InputStream> refused = get(HttpRequest.newBuilder());

        assertThat(refused.statusCode()).isEqualTo(401);
        assertThat(streams.count()).isZero();
    }

    private void commit(UUID customer, UUID event, NotificationType type) {
        transaction.executeWithoutResult(
                _ -> notifyCustomer.notify(notification(customer, event, type)));
    }

    private static NewNotification notification(UUID customer, UUID event, NotificationType type) {
        return new NewNotification(customer, event, type, "A test.", Events.now());
    }

    private Tab open(UUID customer) throws Exception {
        HttpResponse<InputStream> answer =
                get(
                        HttpRequest.newBuilder()
                                .header("Authorization", "Bearer " + tokens.token(customer)));
        assertThat(answer.statusCode()).isEqualTo(200);
        assertThat(answer.headers().firstValue("Content-Type"))
                .hasValueSatisfying(type -> assertThat(type).startsWith("text/event-stream"));
        return new Tab(
                new BufferedReader(new InputStreamReader(answer.body(), StandardCharsets.UTF_8)));
    }

    private HttpResponse<InputStream> get(HttpRequest.Builder request) throws Exception {
        URI address = URI.create("http://localhost:" + port + "/v1/events");
        return HttpClient.newHttpClient()
                .send(request.uri(address).build(), BodyHandlers.ofInputStream());
    }

    private record Tab(BufferedReader stream) {

        /** Waits for the next event's data, past any comment. Null once the stream has ended. */
        @Nullable String nextEvent() {
            try {
                String line = stream.readLine();
                while (line != null && !line.startsWith("data:")) {
                    line = stream.readLine();
                }
                return line == null ? null : line.substring("data:".length());
            } catch (IOException e) {
                throw new IllegalStateException("The stream broke off", e);
            }
        }

        void close() throws IOException {
            stream.close();
        }
    }
}
