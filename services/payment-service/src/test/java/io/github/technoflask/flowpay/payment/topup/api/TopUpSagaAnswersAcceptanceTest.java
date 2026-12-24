package io.github.technoflask.flowpay.payment.topup.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.shared.api.UnavailableProblem;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga.AwaitingPayment;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;
import io.github.technoflask.flowpay.payment.topup.persistence.TopUpRepository;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.testing.TestTokens;
import java.io.IOException;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * What the endpoints answer for what the workflow engine says, with a scripted saga: {@code
 * recover}, and a Top-up started while Temporal is out. The real recovery is {@code
 * TopUpRecoveryTest}'s, the real outage {@code TemporalUnreachableTest}'s.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TopUpAcceptanceTest.Fakes.class)
class TopUpSagaAnswersAcceptanceTest {

    private static final TestTokens tokens = new TestTokens();

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "payment");
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", tokens::issuer);
    }

    @LocalServerPort private int port;
    @Autowired private ObjectMapper json;
    @Autowired private TopUpRepository topUps;
    @MockitoBean private TopUpSaga saga;

    private RestClient http;
    private UUID asha;

    @BeforeEach
    void setUp() {
        http = RestClient.create("http://localhost:" + port);
        asha = UUID.randomUUID();
    }

    /** 202: its workflow moves it from here. The row itself isn't touched. */
    @Test
    void opsRecoversATopUpWhoseWorkflowDied() {
        UUID id = paidTopUp();
        when(saga.recover(id)).thenReturn(true);

        Response recovering = recover(opsToken(), id);

        assertThat(recovering.status()).isEqualTo(202);
        assertThat(recovering.body().get("state").asString()).isEqualTo("PAID");
        assertThat(topUps.find(id).orElseThrow().state()).isEqualTo(TopUpState.PAID);
    }

    @Test
    void aWorkflowThatDidNotDieIsAConflict() {
        UUID id = paidTopUp();
        when(saga.recover(id)).thenReturn(false);

        Response conflict = recover(opsToken(), id);

        assertThat(conflict.status()).isEqualTo(409);
        assertThat(conflict.code()).isEqualTo(TopUpOpsController.NOT_RECOVERABLE);
    }

    @Test
    void onlyOpsMayRecover() {
        UUID id = paidTopUp();

        Response denied = recover(tokens.token(asha), id);

        assertThat(denied.status()).isEqualTo(403);
        assertThat(denied.code()).isEqualTo("PAYMENT_OPS_ONLY");
        verify(saga, never()).recover(any());
    }

    @Test
    void aTopUpThatDoesNotExistIsNotFound() {
        assertThat(recover(opsToken(), UUID.randomUUID()).status()).isEqualTo(404);
        verify(saga, never()).recover(any());
    }

    @Test
    void aRecoverThatCannotReachTemporalIsWorthRepeating() {
        UUID id = paidTopUp();
        when(saga.recover(id)).thenThrow(temporalIsOut());

        Response unavailable = recover(opsToken(), id);

        assertThat(unavailable.status()).isEqualTo(503);
        assertThat(unavailable.code()).isEqualTo(UnavailableProblem.CODE);
        assertThat(unavailable.retryAfter()).isNotNull();
    }

    /** Nothing charged, and the row stays CREATED: the same key works once Temporal is back. */
    @Test
    void aTopUpStartedDuringAnOutageIs503AndTheSameKeyWorksLater() {
        String key = "key-" + UUID.randomUUID();
        when(saga.startOrAttach(any(), any()))
                .thenThrow(temporalIsOut())
                .thenReturn(new AwaitingPayment("pi_test_secret"));

        Response unavailable = start(key);

        assertThat(unavailable.status()).isEqualTo(503);
        assertThat(unavailable.code()).isEqualTo(UnavailableProblem.CODE);
        assertThat(unavailable.retryAfter()).isNotNull();

        Response later = start(key);

        assertThat(later.status()).isEqualTo(201);
        assertThat(later.body().get("clientSecret").asString()).isEqualTo("pi_test_secret");
        // Started twice for one and the same Top-up, never marked FAILED in between.
        UUID id = UUID.fromString(later.body().get("id").asString());
        assertThat(topUps.find(id).orElseThrow().state()).isEqualTo(TopUpState.CREATED);
    }

    private static TopUpSaga.UnavailableException temporalIsOut() {
        return new TopUpSaga.UnavailableException("Temporal is out", new IOException("refused"));
    }

    /** Charged, and its workflow died before it funded the Wallet. */
    private UUID paidTopUp() {
        UUID id = UUID.randomUUID();
        Instant then = Instant.parse("2026-11-01T10:00:00Z");
        topUps.insertIfKeyIsNew(
                new TopUp(
                        id,
                        asha,
                        "key-" + id,
                        Money.parse("500.00", Currency.INR),
                        TopUpState.PAID,
                        null,
                        "pi_" + id.toString().replace("-", ""),
                        null,
                        then,
                        then));
        return id;
    }

    private String opsToken() {
        return tokens.token(UUID.randomUUID(), TestTokens.roles("ops"));
    }

    private Response recover(String token, UUID id) {
        return http.post()
                .uri("/v1/ops/top-ups/" + id + "/recover")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange(this::read);
    }

    private Response start(String key) {
        return http.post()
                .uri("/v1/top-ups")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.token(asha))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"amount\": \"500\", \"currency\": \"INR\"}")
                .exchange(this::read);
    }

    private record Response(int status, @Nullable String retryAfter, JsonNode body) {

        String code() {
            return body.get("code").asString();
        }
    }

    private Response read(HttpRequest request, ConvertibleClientHttpResponse response)
            throws IOException {
        return new Response(
                response.getStatusCode().value(),
                response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER),
                json.readTree(response.getBody().readAllBytes()));
    }
}
