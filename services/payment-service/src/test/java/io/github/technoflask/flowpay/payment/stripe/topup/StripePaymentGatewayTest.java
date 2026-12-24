package io.github.technoflask.flowpay.payment.stripe.topup;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.stripe.StripeClient;
import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.stripe.StripeProperties;
import io.github.technoflask.flowpay.payment.stripe.StripeTestClient;
import io.github.technoflask.flowpay.payment.topup.domain.ChargeDisputedException;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.PaymentIntent;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.PaymentStatus;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.Refund;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.RefundStatus;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGatewayRejectedException;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGatewayUnavailableException;
import java.time.Duration;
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
    void createsACardOnlyPaymentIntentWithAutomatic3dsKeyedByTheTopUp() {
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
                                equalTo("automatic"))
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
                .isInstanceOf(PaymentGatewayUnavailableException.class);
    }

    @Test
    void withoutAKeyNothingIsSent() {
        StripePaymentGateway unconfigured = gatewayWith("");

        assertThatThrownBy(() -> unconfigured.createPaymentIntent(UUID.randomUUID(), inr("500.00")))
                .isInstanceOf(PaymentGatewayRejectedException.class);
        assertThat(stripe.getAllServeEvents()).isEmpty();
    }

    /** A cancel Stripe accepts answers with the cancelled PaymentIntent (S-18.10). */
    @Test
    void aCancelStripeAcceptsIsCanceled() {
        stripe.stubFor(
                post("/v1/payment_intents/pi_3Test/cancel")
                        .willReturn(json(200, intent("canceled"))));

        assertThat(gateway.cancelPaymentIntent("pi_3Test")).isEqualTo(PaymentStatus.CANCELED);
    }

    /**
     * Stripe refuses to cancel a PaymentIntent that succeeded or is processing. That refusal is an
     * answer: the adapter reads the status it refers to, so a charged card is never cancelled.
     */
    @Test
    void aRefusedCancelAnswersWithTheRealStatus() {
        stripe.stubFor(
                post("/v1/payment_intents/pi_3Test/cancel")
                        .willReturn(
                                json(
                                        400,
                                        """
                                        {"error": {"type": "invalid_request_error",
                                         "code": "payment_intent_unexpected_state",
                                         "message": "This PaymentIntent's status is succeeded"}}
                                        """)));
        stripe.stubFor(
                get("/v1/payment_intents/pi_3Test").willReturn(json(200, intent("succeeded"))));

        assertThat(gateway.cancelPaymentIntent("pi_3Test")).isEqualTo(PaymentStatus.SUCCEEDED);
    }

    @Test
    void readsStripesStatusesInOurWords() {
        stripe.stubFor(
                get("/v1/payment_intents/pi_3Test").willReturn(json(200, intent("processing"))));
        assertThat(gateway.paymentStatus("pi_3Test")).isEqualTo(PaymentStatus.PROCESSING);

        stripe.stubFor(
                get("/v1/payment_intents/pi_3Test")
                        .willReturn(json(200, intent("requires_action"))));
        assertThat(gateway.paymentStatus("pi_3Test")).isEqualTo(PaymentStatus.AWAITING_CUSTOMER);
    }

    /**
     * A full refund keyed {@code refund-<topUpId>}: the PaymentIntent already holds the bare id as
     * its key, and Stripe's keys are account-wide (S-21.4).
     */
    @Test
    void refundsThePaymentInFullKeyedApartFromThePaymentIntent() {
        stripe.stubFor(post("/v1/refunds").willReturn(json(200, refund("re_3Test", "pending"))));
        UUID topUpId = UUID.randomUUID();

        Refund refund = gateway.refund(topUpId, "pi_3Test");

        assertThat(refund).isEqualTo(new Refund("re_3Test", RefundStatus.PENDING, null));
        stripe.verify(
                postRequestedFor(urlEqualTo("/v1/refunds"))
                        .withHeader("Idempotency-Key", equalTo("refund-" + topUpId))
                        .withFormParam("payment_intent", equalTo("pi_3Test")));
        // No amount: Stripe refunds what is left, which for us is all of it.
        assertThat(
                        stripe.findAll(postRequestedFor(urlEqualTo("/v1/refunds")))
                                .getFirst()
                                .getBodyAsString())
                .doesNotContain("amount");
    }

    /** "Already refunded" is an answer: the live refund behind it is adopted (S-21.4). */
    @Test
    void anAlreadyRefundedPaymentAnswersWithItsLiveRefund() {
        stripe.stubFor(post("/v1/refunds").willReturn(json(400, error("charge_already_refunded"))));
        stripe.stubFor(
                get(urlPathEqualTo("/v1/refunds"))
                        .willReturn(
                                json(
                                        200,
                                        """
                                        {"object": "list", "url": "/v1/refunds", "has_more": false,
                                         "data": [%s, %s]}
                                        """
                                                .formatted(
                                                        refund("re_3Failed", "failed"),
                                                        refund("re_3Human", "succeeded")))));

        Refund adopted = gateway.refund(UUID.randomUUID(), "pi_3Test");

        assertThat(adopted.id()).isEqualTo("re_3Human");
        assertThat(adopted.status()).isEqualTo(RefundStatus.SUCCEEDED);
    }

    /** A disputed charge isn't refunded, and isn't a rejected request either (S-21.5). */
    @Test
    void aDisputedChargeIsNotRefunded() {
        stripe.stubFor(post("/v1/refunds").willReturn(json(400, error("charge_disputed"))));

        assertThatThrownBy(() -> gateway.refund(UUID.randomUUID(), "pi_3Test"))
                .isInstanceOf(ChargeDisputedException.class);
    }

    @Test
    void readsStripesRefundStatusesInOurWords() {
        for (String status : List.of("pending", "succeeded", "failed", "canceled")) {
            stripe.stubFor(
                    get("/v1/refunds/re_3Test").willReturn(json(200, refund("re_3Test", status))));
            assertThat(gateway.refundStatus("re_3Test").status().name())
                    .isEqualTo(status.toUpperCase(java.util.Locale.ROOT));
        }
        stripe.stubFor(
                get("/v1/refunds/re_3Test")
                        .willReturn(json(200, refund("re_3Test", "requires_action"))));
        assertThat(gateway.refundStatus("re_3Test").status()).isEqualTo(RefundStatus.PENDING);
        stripe.stubFor(
                get("/v1/refunds/re_3Test")
                        .willReturn(json(200, refund("re_3Test", "brand_new_status"))));
        assertThatThrownBy(() -> gateway.refundStatus("re_3Test"))
                .isInstanceOf(PaymentGatewayRejectedException.class);
    }

    /** Every refund of the payment, whoever made it; only a pending or succeeded one is live. */
    @Test
    void listsAPaymentsRefunds() {
        stripe.stubFor(
                get(urlPathEqualTo("/v1/refunds"))
                        .willReturn(
                                json(
                                        200,
                                        """
                                        {"object": "list", "url": "/v1/refunds", "has_more": false,
                                         "data": [%s, %s]}
                                        """
                                                .formatted(
                                                        refund("re_3Human", "pending"),
                                                        refund("re_3Failed", "failed")))));

        List<Refund> refunds = gateway.refunds("pi_3Test");

        assertThat(refunds).extracting(Refund::id).containsExactly("re_3Human", "re_3Failed");
        assertThat(refunds).extracting(Refund::live).containsExactly(true, false);
    }

    private static String refund(String id, String status) {
        String reason = status.equals("failed") ? "\"expired_or_canceled_card\"" : "null";
        return """
               {"id": "%s", "object": "refund", "amount": 50000, "currency": "inr",
                "payment_intent": "pi_3Test", "status": "%s", "failure_reason": %s}
               """
                .formatted(id, status, reason);
    }

    private static String error(String code) {
        return """
               {"error": {"type": "invalid_request_error", "code": "%s", "message": "%s"}}
               """
                .formatted(code, code);
    }

    private static String intent(String status) {
        return """
               {"id": "pi_3Test", "object": "payment_intent", "amount": 50000,
                "currency": "inr", "status": "%s"}
               """
                .formatted(status);
    }

    private StripePaymentGateway gatewayWith(String key) {
        StripeProperties properties =
                new StripeProperties(key, "", "", Duration.ofMinutes(5), stripe.baseUrl());
        StripeClient client = StripeTestClient.of(properties);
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
