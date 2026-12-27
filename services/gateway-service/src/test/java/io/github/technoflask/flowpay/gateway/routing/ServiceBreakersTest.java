package io.github.technoflask.flowpay.gateway.routing;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.Fault;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.technoflask.flowpay.gateway.GatewayTest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;

/** The real settings. The tests end an open breaker's 10 seconds themselves, so none races them. */
class ServiceBreakersTest extends GatewayTest {

    private static final String TOP_UPS = "/api/v1/top-ups";
    private static final String WALLET = "/api/v1/wallets/me";
    private static final String WEBHOOK = "/webhooks/stripe";

    /** How many must be seen before a breaker decides anything. */
    private static final int MINIMUM = 10;

    @Autowired private CircuitBreakerRegistry breakers;

    @BeforeEach
    void allClosed() {
        breakers.getAllCircuitBreakers().forEach(CircuitBreaker::reset);
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 502, 504})
    void aFailingServiceIsLeftAloneAndTheOthersStillAnswer(int status) {
        answer(payment, aResponse().withStatus(status));
        // Its own path: a hung answer from another test may still be on its way to the stand-in.
        String path = TOP_UPS + "/" + status;
        assertThat(statuses(MINIMUM, path)).containsOnly(status);

        customer(HttpMethod.GET, path)
                .exchange()
                .expectStatus()
                .isEqualTo(503)
                .expectHeader()
                .exists(HttpHeaders.RETRY_AFTER)
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("TEMPORARILY_UNAVAILABLE");

        payment.verify(MINIMUM, anyRequestedFor(urlEqualTo("/v1/top-ups/" + status)));
        assertThat(status(WALLET)).isEqualTo(200);
    }

    @Test
    void brokenConnectionsOpenIt() {
        answer(payment, aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER));

        assertThat(statuses(MINIMUM, TOP_UPS)).containsOnly(502);

        assertThat(status(TOP_UPS)).isEqualTo(503);
    }

    @Test
    void aHungServiceOpensIt() throws Exception {
        answer(payment, ok().withFixedDelay(HUNG_MS));

        assertThat(atOnce(MINIMUM, () -> status(TOP_UPS))).containsOnly(504);

        assertThat(status(TOP_UPS)).isEqualTo(503);
    }

    @Test
    void aServiceThatHangsOnAWriteOpensItToo() throws Exception {
        answer(payment, ok().withFixedDelay(HUNG_MS));

        assertThat(atOnce(MINIMUM, this::startATopUp)).containsOnly(504);

        assertThat(startATopUp()).isEqualTo(503);
    }

    /** Refusals are correct answers, and a 503 comes from a service that still works in part. */
    @ParameterizedTest
    @ValueSource(ints = {400, 404, 409, 422, 429, 503})
    void otherAnswersNeverOpenIt(int status) {
        answer(payment, aResponse().withStatus(status));

        // Had it opened, the rest would be 503s from the gateway, and never reach the service.
        String path = TOP_UPS + "/" + status;
        assertThat(statuses(3 * MINIMUM, path)).containsOnly(status);

        payment.verify(3 * MINIMUM, anyRequestedFor(urlEqualTo("/v1/top-ups/" + status)));
    }

    @Test
    void aFewFailuresAmongManyAnswersDontOpenIt() {
        statuses(2 * MINIMUM, TOP_UPS);
        answer(payment, aResponse().withStatus(500));

        assertThat(statuses(MINIMUM, TOP_UPS)).containsOnly(500);
    }

    @Test
    void anOpenBreakerTriesAgainAfterTenSeconds() {
        assertThat(
                        paymentBreaker()
                                .getCircuitBreakerConfig()
                                .getWaitIntervalFunctionInOpenState()
                                .apply(1))
                .isEqualTo(10_000L);
    }

    @Test
    void itClosesAgainOnceTheServiceIsBack() {
        answer(payment, aResponse().withStatus(500));
        statuses(MINIMUM, TOP_UPS);
        assertThat(status(TOP_UPS)).isEqualTo(503);

        answer(payment, ok());
        paymentBreaker().transitionToHalfOpenState();

        assertThat(statuses(2 * MINIMUM, TOP_UPS)).containsOnly(200);
        assertThat(paymentBreaker().getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void whileTheServiceIsStillBrokenOnlyAFewGetThroughToFindOut() {
        answer(payment, aResponse().withStatus(500));
        statuses(MINIMUM, TOP_UPS);

        paymentBreaker().transitionToHalfOpenState();

        assertThat(statuses(6, TOP_UPS)).containsExactly(500, 500, 500, 503, 503, 503);
    }

    @Test
    void stripesWebhooksShareTheirServicesBreaker() {
        answer(payment, aResponse().withStatus(500));
        statuses(MINIMUM, TOP_UPS);

        // Stripe sends it again later.
        anonymous(HttpMethod.POST, WEBHOOK).exchange().expectStatus().isEqualTo(503);
    }

    private CircuitBreaker paymentBreaker() {
        return breakers.circuitBreaker("payment");
    }

    private static <T> List<T> atOnce(int times, Callable<T> call) throws Exception {
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            List<T> answers = new ArrayList<>();
            for (Future<T> done : threads.invokeAll(Collections.nCopies(times, call))) {
                answers.add(done.get());
            }
            return answers;
        }
    }

    private List<Integer> statuses(int times, String path) {
        return IntStream.range(0, times).mapToObj(_ -> status(path)).toList();
    }

    private int startATopUp() {
        return customer(HttpMethod.POST, TOP_UPS)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"amount\": \"100.00\"}")
                .exchange()
                .returnResult()
                .getStatus()
                .value();
    }

    private int status(String path) {
        return customer(HttpMethod.GET, path).exchange().returnResult().getStatus().value();
    }

    private static void answer(WireMockServer service, ResponseDefinitionBuilder answer) {
        service.stubFor(any(anyUrl()).willReturn(answer));
    }
}
