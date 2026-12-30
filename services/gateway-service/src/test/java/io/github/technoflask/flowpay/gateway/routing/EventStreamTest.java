package io.github.technoflask.flowpay.gateway.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.technoflask.flowpay.gateway.GatewayTest;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

/**
 * An event stream from notification-service to a browser, through the gateway. The stand-in service
 * sends an event only when the test says so, which WireMock can't do.
 */
@Timeout(30)
class EventStreamTest extends GatewayTest {

    /** Past the 3s read timeout of these tests. */
    private static final Duration PAST_THE_TIMEOUT = Duration.ofSeconds(5);

    /** The service's end of each stream the gateway has opened. */
    private static final BlockingQueue<HttpExchange> opened = new LinkedBlockingQueue<>();

    private static final HttpServer service = startService();

    @LocalServerPort private int port;
    @Autowired private CircuitBreakerRegistry breakers;

    @TestConfiguration
    static class NotificationIsTheStreamingService {

        @Bean
        @Primary
        ServiceAddresses addresses() {
            return new ServiceAddresses(
                    URI.create(kyc.baseUrl()),
                    URI.create(wallet.baseUrl()),
                    URI.create("http://localhost:" + service.getAddress().getPort()),
                    URI.create(payment.baseUrl()),
                    URI.create(reporting.baseUrl()));
        }
    }

    @BeforeEach
    void freshBreaker() {
        breaker().reset();
    }

    @AfterAll
    static void stopService() {
        service.stop(0);
    }

    @Test
    void eachEventArrivesBeforeTheNextIsSent() throws Exception {
        try (Stream stream = open()) {
            for (int i = 1; i <= 3; i++) {
                stream.send("event-" + i);
                assertThat(stream.receive()).isEqualTo("event-" + i);
            }
        }
    }

    @Disabled("Until the stream's route has a longer timeout of its own")
    @Test
    void aBusyStreamOutlivesTheReadTimeout() throws Exception {
        try (Stream stream = open()) {
            long end = System.nanoTime() + PAST_THE_TIMEOUT.toNanos();
            while (System.nanoTime() < end) {
                stream.send("tick");
                assertThat(stream.receive()).isEqualTo("tick");
                Thread.sleep(250);
            }
        }
    }

    @Disabled("Until the stream's route has a longer timeout of its own")
    @Test
    void aQuietStreamOutlivesTheReadTimeout() throws Exception {
        try (Stream stream = open()) {
            Thread.sleep(PAST_THE_TIMEOUT);

            stream.send("late");
            assertThat(stream.receive()).isEqualTo("late");
        }
    }

    @Test
    void whenTheBrowserLeavesTheServiceFindsOutAndIsNotBlamed() throws Exception {
        Stream stream = open();
        stream.close();

        assertThatThrownBy(
                        () -> {
                            while (true) {
                                stream.send("anyone there?");
                                Thread.sleep(50);
                            }
                        })
                .isInstanceOf(IOException.class);
        assertThat(breaker().getMetrics().getNumberOfFailedCalls()).isZero();
    }

    @Test
    void whenTheServiceStopsTheBrowserFindsOut() throws Exception {
        try (Stream stream = open()) {
            stream.fromService().close();

            assertThat(stream.hasEnded()).isTrue();
        }
        assertThat(breaker().getMetrics().getNumberOfFailedCalls()).isZero();
    }

    private CircuitBreaker breaker() {
        return breakers.circuitBreaker("notification");
    }

    /** Opens a stream as a browser would, and sees its first event through. */
    private Stream open() throws Exception {
        HttpClient browser = HttpClient.newHttpClient();
        HttpRequest request =
                HttpRequest.newBuilder(
                                URI.create(
                                        "http://localhost:"
                                                + port
                                                + "/api/v1/notifications/stream"))
                        .header(HttpHeaders.ACCEPT, MediaType.TEXT_EVENT_STREAM_VALUE)
                        .header(
                                HttpHeaders.AUTHORIZATION,
                                "Bearer " + tokens.token(UUID.randomUUID()))
                        .build();
        CompletableFuture<HttpResponse<InputStream>> answer =
                browser.sendAsync(request, BodyHandlers.ofInputStream());

        HttpExchange fromService = opened.take();
        send(fromService, "hello");
        InputStream body = answer.get().body();
        Stream stream =
                new Stream(
                        fromService,
                        new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8)));
        assertThat(stream.receive()).isEqualTo("hello");
        return stream;
    }

    private static void send(HttpExchange exchange, String event) throws IOException {
        exchange.getResponseBody()
                .write(("data:" + event + "\n\n").getBytes(StandardCharsets.UTF_8));
        exchange.getResponseBody().flush();
    }

    private static HttpServer startService() {
        try {
            HttpServer server =
                    HttpServer.create(
                            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext(
                    "/v1/notifications/stream",
                    exchange -> {
                        exchange.getResponseHeaders()
                                .set(HttpHeaders.CONTENT_TYPE, MediaType.TEXT_EVENT_STREAM_VALUE);
                        // Length 0 means "unknown": the answer stays open until the test closes it.
                        exchange.sendResponseHeaders(200, 0);
                        opened.add(exchange);
                    });
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Both ends of one open stream. */
    private record Stream(HttpExchange fromService, BufferedReader toBrowser)
            implements AutoCloseable {

        void send(String event) throws IOException {
            EventStreamTest.send(fromService, event);
        }

        /** Waits for the next event. */
        String receive() throws IOException {
            String data = toBrowser.readLine();
            assertThat(data).as("the stream was cut").isNotNull();
            assertThat(toBrowser.readLine()).isEmpty();
            return data.substring("data:".length());
        }

        /** Whether the browser is told the stream is over, by its end or by a broken connection. */
        boolean hasEnded() {
            try {
                return toBrowser.readLine() == null;
            } catch (IOException e) {
                return true;
            }
        }

        /** The browser leaves. */
        @Override
        public void close() throws IOException {
            toBrowser.close();
        }
    }
}
