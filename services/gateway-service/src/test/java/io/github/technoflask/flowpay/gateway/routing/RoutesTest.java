package io.github.technoflask.flowpay.gateway.routing;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;

import io.github.technoflask.flowpay.gateway.GatewayTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;

class RoutesTest extends GatewayTest {

    /** One row per endpoint the services have today, called by the role it is for. */
    @ParameterizedTest
    @CsvSource({
        "customer, POST, /api/v1/kyc/applications, kyc",
        "customer, GET, /api/v1/kyc/applications/current, kyc",
        "customer, GET, /api/v1/wallets/me, wallet",
        "customer, GET, /api/v1/wallets/me/activity, wallet",
        "customer, POST, /api/v1/transfers, wallet",
        "customer, GET, /api/v1/transfers/42, wallet",
        "customer, GET, /api/v1/fundings/42, wallet",
        "ops, POST, /api/v1/ops/fundings/42/cancel, wallet",
        "customer, POST, /api/v1/top-ups, payment",
        "customer, GET, /api/v1/top-ups/42, payment",
        "ops, POST, /api/v1/ops/top-ups/42/manual-settlement, payment",
        "ops, POST, /api/v1/ops/disputes/42/money-step-retry, payment",
        "customer, GET, /api/v1/notifications, notification",
        "customer, POST, /api/v1/notifications/42/read, notification",
        "customer, GET, /api/v1/events, notification",
        "admin, GET, /api/v1/admin/summary, reporting",
    })
    void eachPathReachesItsService(String role, String method, String path, String service) {
        withRole(role, HttpMethod.valueOf(method), path)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .isEqualTo(service);
    }

    @Test
    void theServiceGetsItsOwnPathTheQueryTheBodyAndTheToken() {
        String token = "Bearer " + tokens.token(UUID.randomUUID());

        anonymous(HttpMethod.POST, "/api/v1/transfers?a=1%2B2")
                .header(HttpHeaders.AUTHORIZATION, token)
                .header("Idempotency-Key", "key-1")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"amount\":\"10.00\"}")
                .exchange()
                .expectStatus()
                .isOk();

        wallet.verify(
                1,
                postRequestedFor(urlEqualTo("/v1/transfers?a=1%2B2"))
                        .withHeader(HttpHeaders.AUTHORIZATION, equalTo(token))
                        .withHeader("Idempotency-Key", equalTo("key-1"))
                        .withRequestBody(equalTo("{\"amount\":\"10.00\"}")));
    }

    @Test
    void aServicesErrorPassesThroughUntouched() {
        String problem = "{\"code\":\"WALLET_INSUFFICIENT_MAIN_BALANCE\"}";
        wallet.stubFor(
                any(anyUrl())
                        .willReturn(
                                aResponse()
                                        .withStatus(422)
                                        .withHeader("Content-Type", "application/problem+json")
                                        .withBody(problem)));

        customer(HttpMethod.POST, "/api/v1/transfers")
                .exchange()
                .expectStatus()
                .isEqualTo(422)
                .expectHeader()
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody(String.class)
                .isEqualTo(problem);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/api/v1/unknown",
                "/api/v1/dev/fundings",
                "/api/actuator/health",
                // The service's own path, without /api.
                "/v1/transfers",
            })
    void anUnlistedPathIsA404AndReachesNoService(String path) {
        customer(HttpMethod.GET, path)
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("NOT_FOUND");

        assertNoServiceWasCalled();
    }

    @Test
    void withoutATokenNothingIsForwarded() {
        anonymous(HttpMethod.GET, "/api/v1/wallets/me")
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("UNAUTHENTICATED");

        assertNoServiceWasCalled();
    }

    /** payment-service checks the signature over the exact bytes, so not one may change. */
    @ParameterizedTest
    @ValueSource(strings = {"/webhooks/stripe", "/webhooks/stripe/disputes"})
    void stripesWebhooksPassWithoutATokenByteForByte(String path) {
        String body = "{\n  \"id\": \"evt_1\",  \"note\": \"₹ é\"\n}";

        anonymous(HttpMethod.POST, path)
                .header("Stripe-Signature", "t=1,v1=abc")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .exchange()
                .expectStatus()
                .isOk();

        payment.verify(
                1,
                postRequestedFor(urlEqualTo(path))
                        .withHeader("Stripe-Signature", equalTo("t=1,v1=abc"))
                        .withRequestBody(equalTo(body)));
    }

    @Test
    void aRedirectGoesBackToTheClientInsteadOfBeingFollowed() {
        wallet.stubFor(
                any(anyUrl())
                        .willReturn(
                                aResponse()
                                        .withStatus(302)
                                        .withHeader("Location", kyc.baseUrl() + "/elsewhere")));

        customer(HttpMethod.POST, "/api/v1/transfers").exchange().expectStatus().isFound();

        wallet.verify(1, postRequestedFor(urlEqualTo("/v1/transfers")));
        kyc.verify(0, getRequestedFor(anyUrl()));
    }

    /** wallet-service names a new Transfer {@code /v1/transfers/42}, which is a 404 out here. */
    @Test
    void aNewResourcesLocationWorksAtTheGateway() {
        wallet.stubFor(
                any(anyUrl())
                        .willReturn(
                                aResponse()
                                        .withStatus(201)
                                        .withHeader("Location", "/v1/transfers/42")));

        customer(HttpMethod.POST, "/api/v1/transfers")
                .exchange()
                .expectStatus()
                .isCreated()
                .expectHeader()
                .valueEquals("Location", "/api/v1/transfers/42");
    }
}
