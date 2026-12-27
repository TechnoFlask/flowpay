package io.github.technoflask.flowpay.gateway.routing;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.binaryEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.technoflask.flowpay.gateway.GatewayTest;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;

/** Clients that send part of a body, on the webhook path, where anyone can. */
@TestPropertySource(properties = "server.tomcat.connection-timeout=2s")
class WholeBodyTest extends GatewayTest {

    private static final String WEBHOOK = "/webhooks/stripe";
    private static final int CLIENTS = 20;

    @LocalServerPort private int port;
    @Autowired private CircuitBreakerRegistry breakers;

    /** It once did: whoever came next got a 400, for a request that was fine. */
    @Test
    void aClientThatStallsSpoilsNobodyElsesRequest() throws Exception {
        for (int round = 0; round < 5; round++) {
            assertThat(stalledClients()).allMatch(line -> line.contains(" 408"));

            for (int i = 0; i < CLIENTS; i++) {
                assertThat(send(new byte[100])).isEqualTo(200);
            }
        }
    }

    /** Or a few such clients could open its breaker, and close it to everyone. */
    @Test
    void clientsThatStallOrHangUpAreNotHeldAgainstTheService() throws Exception {
        stalledClients();
        for (int i = 0; i < CLIENTS; i++) {
            sendHalfABody().close();
        }
        // The gateway has given up on all of them by now.
        Thread.sleep(2500);

        payment.verify(0, anyRequestedFor(anyUrl()));
        assertThat(breakers.circuitBreaker("payment").getMetrics().getNumberOfFailedCalls())
                .isZero();
        assertThat(send(new byte[100])).isEqualTo(200);
    }

    @Test
    void theLargestBodyArrivesUnchangedAndOneByteMoreIsA413() {
        byte[] largest = new byte[WholeBody.LARGEST_BYTES];
        for (int i = 0; i < largest.length; i++) {
            largest[i] = (byte) i;
        }
        assertThat(send(largest)).isEqualTo(200);
        payment.verify(
                1, postRequestedFor(urlEqualTo(WEBHOOK)).withRequestBody(binaryEqualTo(largest)));

        assertThat(send(new byte[WholeBody.LARGEST_BYTES + 1])).isEqualTo(413);
        payment.verify(1, anyRequestedFor(anyUrl()));
    }

    private int send(byte[] body) {
        return anonymous(HttpMethod.POST, WEBHOOK)
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(body)
                .exchange()
                .returnResult()
                .getStatus()
                .value();
    }

    /**
     * Each sends half a body, waits for an answer, and closes. Returns the answers' first lines.
     */
    private List<String> stalledClients() throws Exception {
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            Callable<String> client = this::stall;
            List<String> answers = new ArrayList<>();
            for (Future<String> answer : threads.invokeAll(Collections.nCopies(CLIENTS, client))) {
                answers.add(answer.get());
            }
            return answers;
        }
    }

    private String stall() throws IOException {
        try (Socket client = sendHalfABody()) {
            return new String(client.getInputStream().readNBytes(15), StandardCharsets.US_ASCII);
        }
    }

    private Socket sendHalfABody() throws IOException {
        Socket client = new Socket("localhost", port);
        String half =
                "POST "
                        + WEBHOOK
                        + " HTTP/1.1\r\nHost: localhost\r\nContent-Length: 100\r\n\r\n0123456789";
        client.getOutputStream().write(half.getBytes(StandardCharsets.US_ASCII));
        client.getOutputStream().flush();
        return client;
    }
}
