package io.github.technoflask.flowpay.payment.stripe;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.stripe.StripeClient;
import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.PaymentIntent;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGatewayRejectedException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * What the Stripe adapter actually sends (S-19.9): the real Stripe SDK against WireMock, which
 * records the HTTP request. The workflow tests fake the whole gateway, so this is the only test of
 * the idempotency key, the metadata, 3-D Secure and the amount in paise.
 */
class StripePaymentGatewayTest {

    private static final String CREATED =
            """
            {"id": "pi_3Test", "object": "payment_intent", "client_secret": "pi_3Test_secret_abc",
             "amount": 50000, "currency": "inr", "status": "requires_payment_method"}
            """;

    private WireMockServer stripe;
    private StripePaymentGateway gateway;

    @BeforeEach
    void startStripe() {
        stripe = new WireMockServer(options().dynamicPort());
        stripe.start();
        gateway = gatewayWith("sk_test_fake");
    }

    @AfterEach
    void stopStripe() {
        stripe.stop();
    }

    @Test
    void createsACardOnlyPaymentIntentWith3dsKeyedByTheTopUp() {
        stripe.stubFor(post("/v1/payment_intents").willReturn(json(200, CREATED)));
        UUID topUpId = UUID.randomUUID();

        PaymentIntent intent = gateway.createPaymentIntent(topUpId, inr("500.00"));

        assertThat(intent).isEqualTo(new PaymentIntent("pi_3Test", "pi_3Test_secret_abc"));
        stripe.verify(
                postRequestedFor(urlEqualTo("/v1/payment_intents"))
                        .withHeader("Idempotency-Key", equalTo(topUpId.toString()))
                        .withHeader("Authorization", equalTo("Bearer sk_test_fake"))
                        .withFormParam("amount", equalTo("50000"))
                        .withFormParam("currency", equalTo("inr"))
                        .withFormParam("metadata[top_up_id]", equalTo(topUpId.toString()))
                        .withFormParam(
                                "payment_method_options[card][request_three_d_secure]",
                                equalTo("any"))
                        // Cards only, under the name the SDK's pinned API version uses.
                        .withFormParam("allowed_payment_method_types[0]", equalTo("card")));
        assertThat(onlyRequest().getBodyAsString())
                .doesNotContain("allowed_payment_method_types[1]");
    }

    @Test
    void sendsTheAmountInPaise() {
        stripe.stubFor(post("/v1/payment_intents").willReturn(json(200, CREATED)));

        gateway.createPaymentIntent(UUID.randomUUID(), inr("1234.56"));

        stripe.verify(
                postRequestedFor(urlEqualTo("/v1/payment_intents"))
                        .withFormParam("amount", equalTo("123456")));
    }

    /** A request Stripe refuses would be refused again: not worth a retry. */
    @Test
    void aRefusedRequestIsRejected() {
        stripe.stubFor(
                post("/v1/payment_intents")
                        .willReturn(
                                json(
                                        400,
                                        """
                                        {"error": {"type": "invalid_request_error",
                                         "message": "Amount must be at least ₹0.50 inr"}}
                                        """)));

        assertThatThrownBy(() -> gateway.createPaymentIntent(UUID.randomUUID(), inr("500.00")))
                .isInstanceOf(PaymentGatewayRejectedException.class);
    }

    /** Stripe's own failure is transient: Temporal retries it, under the same idempotency key. */
    @Test
    void stripesOwnFailureIsTransient() {
        stripe.stubFor(
                post("/v1/payment_intents")
                        .willReturn(
                                json(
                                        500,
                                        """
                                        {"error": {"type": "api_error", "message": "boom"}}
                                        """)));

        assertThatThrownBy(() -> gateway.createPaymentIntent(UUID.randomUUID(), inr("500.00")))
                .isInstanceOf(StripePaymentGateway.StripeUnavailableException.class);
    }

    @Test
    void withoutAKeyNothingIsSent() {
        StripePaymentGateway unconfigured = gatewayWith("");

        assertThatThrownBy(() -> unconfigured.createPaymentIntent(UUID.randomUUID(), inr("500.00")))
                .isInstanceOf(PaymentGatewayRejectedException.class);
        assertThat(stripe.getAllServeEvents()).isEmpty();
    }

    private StripePaymentGateway gatewayWith(String key) {
        StripeProperties properties = new StripeProperties(key, stripe.baseUrl());
        StripeClient client = new StripeConfiguration().stripeClient(properties);
        return new StripePaymentGateway(client, properties);
    }

    private LoggedRequest onlyRequest() {
        List<LoggedRequest> requests =
                stripe.findAll(postRequestedFor(urlEqualTo("/v1/payment_intents")));
        assertThat(requests).hasSize(1);
        return requests.getFirst();
    }

    private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder json(
            int status, String body) {
        return aResponse()
                .withStatus(status)
                .withHeader("Content-Type", "application/json")
                .withBody(body);
    }

    private static Money inr(String amount) {
        return Money.parse(amount, Currency.INR);
    }
}
