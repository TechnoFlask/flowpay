package io.github.technoflask.flowpay.payment.topup.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.topup.api.TopUpAcceptanceTest.FakeGateway;
import io.github.technoflask.flowpay.payment.topup.domain.ManualSettlement;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.Refund;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.RefundStatus;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;
import io.github.technoflask.flowpay.payment.topup.persistence.TopUpRepository;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.testing.TestTokens;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * {@code POST /v1/ops/top-ups/{id}/manual-settlement} over HTTP (S-21.9): an operator records that
 * a failed refund was paid back outside Stripe, and the Customer's view of the Top-up ends
 * honestly. The Top-ups are written straight to the table, in the state the workflow would have
 * left them.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TopUpAcceptanceTest.Fakes.class)
class ManualSettlementAcceptanceTest {

    /** The bank transfer's. */
    private static final String REFERENCE = "UTR-2026-001";

    private static final TestTokens tokens = new TestTokens();

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "payment");
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", tokens::issuer);
    }

    @LocalServerPort private int port;
    @Autowired private ObjectMapper json;
    @Autowired private TopUpRepository topUps;
    @Autowired private FakeGateway gateway;

    private RestClient http;
    private UUID asha;
    private UUID operator;

    @BeforeEach
    void setUp() {
        http = RestClient.create("http://localhost:" + port);
        asha = UUID.randomUUID();
        operator = UUID.randomUUID();
    }

    /** The Customer sees "contact support" until ops settles it, then REFUNDED_MANUALLY. */
    @Test
    void opsSettlesAFailedRefundAndTheCustomerSeesIt() {
        UUID id = topUpIn(TopUpState.REFUND_FAILED);
        JsonNode before = json(get(asha, id));
        assertThat(before.get("state").asString()).isEqualTo("REFUND_FAILED");
        assertThat(before.get("failureCode").asString()).isEqualTo("PAYMENT_REFUND_FAILED");
        assertThat(before.get("walletDeclineReason").asString()).isEqualTo("WALLET_NOT_OPEN");

        Response settled = settle(opsToken(), id);

        assertThat(settled.status()).isEqualTo(200);
        assertThat(json(settled).get("state").asString()).isEqualTo("REFUNDED_MANUALLY");
        JsonNode after = json(get(asha, id));
        assertThat(after.get("state").asString()).isEqualTo("REFUNDED_MANUALLY");
        assertThat(after.get("failureCode").isNull()).isTrue();
        assertThat(after.get("walletDeclineReason").asString()).isEqualTo("WALLET_NOT_OPEN");
        // The same request again changes nothing and answers the same.
        assertThat(settle(opsToken(), id).status()).isEqualTo(200);
        assertThat(topUps.findSettlement(id)).contains(new ManualSettlement(operator, REFERENCE));
        // Internal: the Customer isn't shown the payment's reference.
        assertThat(get(asha, id).body()).doesNotContain(REFERENCE);
    }

    /** Another reference is another payment: refused, so a second transfer is noticed. */
    @Test
    void aSecondPaymentForTheSameTopUpIsAConflict() {
        UUID id = topUpIn(TopUpState.REFUND_FAILED);
        settle(opsToken(), id);

        Response second = settle(opsToken(), id, "{\"reference\": \"UTR-SECOND\"}");

        assertThat(second.status()).isEqualTo(409);
        assertThat(json(second).get("code").asString())
                .isEqualTo(TopUpOpsController.SETTLED_OTHERWISE);
        assertThat(topUps.findSettlement(id)).contains(new ManualSettlement(operator, REFERENCE));
    }

    /** Stripe has a refund on its way or done: paying by hand would pay the Customer twice. */
    @ParameterizedTest
    @EnumSource(
            value = RefundStatus.class,
            names = {"SUCCEEDED", "PENDING"})
    void aTopUpStripeIsRefundingIsNotSettledByHand(RefundStatus status) {
        UUID id = topUpIn(TopUpState.REFUND_FAILED);
        gateway.refundsAtStripe.put(
                FakeGateway.paymentIntentId(id.toString()),
                List.of(
                        new Refund("re_failedFirst", RefundStatus.FAILED, "declined"),
                        new Refund("re_byHand", status, null)));

        Response refused = settle(opsToken(), id);

        assertThat(refused.status()).isEqualTo(409);
        assertThat(json(refused).get("code").asString())
                .isEqualTo(TopUpOpsController.REFUNDED_AT_PROVIDER);
        assertThat(json(refused).get("detail").asString()).contains("re_byHand");
        assertThat(topUps.find(id).orElseThrow().state()).isEqualTo(TopUpState.REFUND_FAILED);
    }

    /** Stripe can't be asked: never settled unchecked. */
    @Test
    void withStripeUnreachableNothingIsSettled() {
        UUID id = topUpIn(TopUpState.REFUND_FAILED);
        gateway.unreachable.add(FakeGateway.paymentIntentId(id.toString()));

        Response unavailable = settle(opsToken(), id);

        assertThat(unavailable.status()).isEqualTo(503);
        assertThat(json(unavailable).get("code").asString()).isEqualTo("TEMPORARILY_UNAVAILABLE");
        assertThat(topUps.find(id).orElseThrow().state()).isEqualTo(TopUpState.REFUND_FAILED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"reference\": \"  \"}"})
    void aSettlementNeedsThePaymentsReference(String body) {
        UUID id = topUpIn(TopUpState.REFUND_FAILED);

        Response invalid = settle(opsToken(), id, body);

        assertThat(invalid.status()).isEqualTo(422);
        assertThat(json(invalid).get("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(topUps.find(id).orElseThrow().state()).isEqualTo(TopUpState.REFUND_FAILED);
    }

    /** A role gate: anyone without {@code ops}, the Top-up's own Customer included, gets 403. */
    @Test
    void onlyOpsMaySettle() {
        UUID id = topUpIn(TopUpState.REFUND_FAILED);

        Response denied = settle(tokens.token(asha), id);

        assertThat(denied.status()).isEqualTo(403);
        assertThat(json(denied).get("code").asString()).isEqualTo("PAYMENT_OPS_ONLY");
        assertThat(topUps.find(id).orElseThrow().state()).isEqualTo(TopUpState.REFUND_FAILED);
    }

    /** Only a Top-up whose refund failed (or is held) owes the Customer money. */
    @Test
    void anyOtherStateIsAConflict() {
        UUID id = topUpIn(TopUpState.REFUNDED);

        Response conflict = settle(opsToken(), id);

        assertThat(conflict.status()).isEqualTo(409);
        assertThat(json(conflict).get("code").asString())
                .isEqualTo(TopUpOpsController.NOT_SETTLEABLE);
        assertThat(topUps.find(id).orElseThrow().state()).isEqualTo(TopUpState.REFUNDED);
    }

    @Test
    void aTopUpThatDoesNotExistIsNotFound() {
        assertThat(settle(opsToken(), UUID.randomUUID()).status()).isEqualTo(404);
    }

    /** A Top-up after a refund, as the workflow leaves it: declined by the Wallet, charged. */
    private UUID topUpIn(TopUpState state) {
        UUID id = UUID.randomUUID();
        Instant then = Instant.parse("2026-11-01T10:00:00Z");
        topUps.insertIfKeyIsNew(
                new TopUp(
                        id,
                        asha,
                        "key-" + id,
                        Money.parse("500.00", Currency.INR),
                        state,
                        "WALLET_NOT_OPEN",
                        FakeGateway.paymentIntentId(id.toString()),
                        FakeGateway.refundId(id.toString()),
                        then,
                        then));
        return id;
    }

    private String opsToken() {
        return tokens.token(operator, TestTokens.roles("ops"));
    }

    private Response settle(String token, UUID id) {
        return settle(token, id, "{\"reference\": \" " + REFERENCE + " \"}");
    }

    private Response settle(String token, UUID id, String body) {
        return http.post()
                .uri("/v1/ops/top-ups/" + id + "/manual-settlement")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .exchange(ManualSettlementAcceptanceTest::read);
    }

    private Response get(UUID caller, UUID id) {
        return http.get()
                .uri("/v1/top-ups/" + id)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.token(caller))
                .exchange(ManualSettlementAcceptanceTest::read);
    }

    private JsonNode json(Response response) {
        return json.readTree(response.body());
    }

    record Response(int status, @Nullable String body) {}

    private static Response read(HttpRequest request, ConvertibleClientHttpResponse response)
            throws IOException {
        return new Response(
                response.getStatusCode().value(),
                new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8));
    }
}
