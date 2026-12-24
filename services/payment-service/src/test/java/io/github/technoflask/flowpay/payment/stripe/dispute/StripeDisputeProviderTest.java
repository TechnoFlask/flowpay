package io.github.technoflask.flowpay.payment.stripe.dispute;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.stripe.StripeClient;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeProvider;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeProvider.Reported;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus;
import io.github.technoflask.flowpay.payment.stripe.StripeCalls;
import io.github.technoflask.flowpay.payment.stripe.StripeProperties;
import io.github.technoflask.flowpay.payment.stripe.StripeTestClient;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The workflow's fetch (S-22.7): the real Stripe SDK against WireMock. */
class StripeDisputeProviderTest {

    private WireMockServer stripe;
    private StripeDisputeProvider provider;

    @BeforeEach
    void startStripe() {
        stripe = new WireMockServer(options().dynamicPort());
        stripe.start();
        StripeProperties properties =
                new StripeProperties(
                        "sk_test_fake", "", "", Duration.ofMinutes(5), stripe.baseUrl());
        StripeClient client = StripeTestClient.of(properties);
        provider = new StripeDisputeProvider(client, properties);
    }

    @AfterEach
    void stopStripe() {
        stripe.stop();
    }

    @Test
    void readsTheDisputesStatusInOurWords() {
        stripe.stubFor(get("/v1/disputes/du_1").willReturn(dispute(200, "warning_under_review")));

        assertThat(provider.fetch("du_1"))
                .isEqualTo(new Reported(DisputeStatus.INQUIRY, "warning_under_review"));
    }

    /** A status Stripe adds later comes back unmapped, for the workflow to alert. */
    @Test
    void aStatusWeDontKnowComesBackUnmapped() {
        stripe.stubFor(get("/v1/disputes/du_1").willReturn(dispute(200, "brand_new_status")));

        assertThat(provider.fetch("du_1")).isEqualTo(new Reported(null, "brand_new_status"));
    }

    /** An id Stripe doesn't know is refused for good; a 5xx is transient. */
    @Test
    void mapsStripesErrorsLikeEveryOtherCall() {
        stripe.stubFor(
                get("/v1/disputes/du_nobody")
                        .willReturn(
                                json(
                                        404,
                                        """
                                        {"error": {"type": "invalid_request_error",
                                         "message": "No such dispute: 'du_nobody'"}}
                                        """)));
        stripe.stubFor(
                get("/v1/disputes/du_down")
                        .willReturn(json(500, "{\"error\": {\"type\": \"api_error\"}}")));

        assertThatThrownBy(() -> provider.fetch("du_nobody"))
                .isInstanceOf(DisputeProvider.RejectedException.class)
                .hasMessageContaining("No such dispute");
        assertThatThrownBy(() -> provider.fetch("du_down"))
                .isInstanceOf(StripeCalls.StripeUnavailableException.class);
    }

    private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder dispute(
            int status, String disputeStatus) {
        return json(
                status,
                """
                {"id": "du_1", "object": "dispute", "amount": 50000, "currency": "inr",
                 "payment_intent": "pi_1", "status": "%s", "reason": "fraudulent"}
                """
                        .formatted(disputeStatus));
    }

    private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder json(
            int status, String body) {
        return aResponse()
                .withStatus(status)
                .withHeader("Content-Type", "application/json")
                .withBody(body);
    }
}
