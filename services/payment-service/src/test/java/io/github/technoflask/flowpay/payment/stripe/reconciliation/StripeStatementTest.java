package io.github.technoflask.flowpay.payment.stripe.reconciliation;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.stripe.StripeClient;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus;
import io.github.technoflask.flowpay.payment.reconciliation.domain.LineCategory;
import io.github.technoflask.flowpay.payment.reconciliation.domain.ProviderAmount;
import io.github.technoflask.flowpay.payment.reconciliation.domain.ProviderStatement.Dispute;
import io.github.technoflask.flowpay.payment.reconciliation.domain.ProviderStatement.Line;
import io.github.technoflask.flowpay.payment.reconciliation.domain.ProviderStatement.Page;
import io.github.technoflask.flowpay.payment.reconciliation.domain.ProviderStatement.Payment;
import io.github.technoflask.flowpay.payment.stripe.StripeProperties;
import io.github.technoflask.flowpay.payment.stripe.StripeTestClient;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The reconciliation's view of Stripe (S-24): the real Stripe SDK against WireMock. */
class StripeStatementTest {

    private static final Instant FROM = Instant.parse("2026-11-22T18:30:00Z");
    private static final Instant TO = Instant.parse("2026-11-23T18:30:00Z");

    private WireMockServer stripe;
    private StripeStatement statement;

    @BeforeEach
    void startStripe() {
        stripe = new WireMockServer(options().dynamicPort());
        stripe.start();
        StripeProperties properties =
                new StripeProperties(
                        "sk_test_fake", "", "", Duration.ofMinutes(5), stripe.baseUrl());
        StripeClient client = StripeTestClient.of(properties);
        statement = new StripeStatement(client, properties);
    }

    @AfterEach
    void stopStripe() {
        stripe.stop();
    }

    /**
     * Each line carries its object's own id, PaymentIntent, amount and currency (not the settlement
     * figures); a payout is skipped; the cursor is the page's last line, skipped or not.
     */
    @Test
    void readsAPageOfTheDaysLinesWithTheirSources() {
        stripe.stubFor(
                get(urlPathEqualTo("/v1/balance_transactions"))
                        .willReturn(
                                json(
                                        200,
                                        """
                                        {"object": "list", "has_more": true, "data": [
                                          {"id": "txn_1", "object": "balance_transaction",
                                           "amount": 600, "currency": "usd", "fee": 18,
                                           "reporting_category": "charge", "type": "charge",
                                           "source": {"id": "ch_1", "object": "charge",
                                             "amount": 50000, "currency": "inr",
                                             "payment_intent": "pi_1"}},
                                          {"id": "txn_2", "object": "balance_transaction",
                                           "amount": -50000, "currency": "inr", "fee": 0,
                                           "reporting_category": "refund", "type": "refund",
                                           "source": {"id": "re_1", "object": "refund",
                                             "amount": 50000, "currency": "inr",
                                             "payment_intent": "pi_2", "status": "succeeded"}},
                                          {"id": "txn_3", "object": "balance_transaction",
                                           "amount": -50000, "currency": "inr", "fee": 1500,
                                           "reporting_category": "dispute", "type": "adjustment",
                                           "source": {"id": "dp_1", "object": "dispute",
                                             "amount": 50000, "currency": "inr",
                                             "payment_intent": "pi_3", "status": "needs_response"}},
                                          {"id": "txn_4", "object": "balance_transaction",
                                           "amount": -90000, "currency": "inr", "fee": 0,
                                           "reporting_category": "payout", "type": "payout",
                                           "source": {"id": "po_1", "object": "payout"}}
                                        ]}
                                        """)));

        Page page = statement.page(FROM, TO, null);

        assertThat(page.lines())
                .containsExactly(
                        new Line(
                                "txn_1",
                                LineCategory.CHARGE,
                                "ch_1",
                                "pi_1",
                                new ProviderAmount(50_000, "inr"),
                                new ProviderAmount(18, "usd")),
                        new Line(
                                "txn_2",
                                LineCategory.REFUND,
                                "re_1",
                                "pi_2",
                                new ProviderAmount(50_000, "inr"),
                                new ProviderAmount(0, "inr")),
                        new Line(
                                "txn_3",
                                LineCategory.DISPUTE,
                                "dp_1",
                                "pi_3",
                                new ProviderAmount(50_000, "inr"),
                                new ProviderAmount(1_500, "inr")));
        assertThat(page.next()).isEqualTo("txn_4");
        stripe.verify(
                getRequestedFor(urlPathEqualTo("/v1/balance_transactions"))
                        .withQueryParam(
                                "created[gte]", equalTo(String.valueOf(FROM.getEpochSecond())))
                        .withQueryParam("created[lt]", equalTo(String.valueOf(TO.getEpochSecond())))
                        .withQueryParam("expand[0]", equalTo("data.source")));
    }

    @Test
    void theLastPageHasNoCursor() {
        stripe.stubFor(
                get(urlPathEqualTo("/v1/balance_transactions"))
                        .withQueryParam("starting_after", equalTo("txn_4"))
                        .willReturn(
                                json(
                                        200,
                                        "{\"object\": \"list\", \"has_more\": false, \"data\": []}")));

        Page page = statement.page(FROM, TO, "txn_4");

        assertThat(page.lines()).isEmpty();
        assertThat(page.next()).isNull();
    }

    @Test
    void readsAPaymentIntentsPaymentAndAnUnknownOneIsEmpty() {
        stripe.stubFor(
                get("/v1/payment_intents/pi_1")
                        .willReturn(
                                json(
                                        200,
                                        """
                                        {"id": "pi_1", "object": "payment_intent",
                                         "status": "succeeded", "amount": 50000,
                                         "amount_received": 50000, "currency": "inr"}
                                        """)));
        stripe.stubFor(get("/v1/payment_intents/pi_nobody").willReturn(missing("payment_intent")));

        assertThat(statement.payment("pi_1"))
                .contains(new Payment(true, new ProviderAmount(50_000, "inr")));
        assertThat(statement.payment("pi_nobody")).isEmpty();
    }

    @Test
    void readsADisputeInOurWords() {
        stripe.stubFor(
                get("/v1/disputes/dp_1")
                        .willReturn(
                                json(
                                        200,
                                        """
                                        {"id": "dp_1", "object": "dispute", "amount": 50000,
                                         "currency": "inr", "payment_intent": "pi_1",
                                         "status": "lost"}
                                        """)));

        assertThat(statement.dispute("dp_1"))
                .contains(
                        new Dispute(DisputeStatus.LOST, "lost", new ProviderAmount(50_000, "inr")));
    }

    private static ResponseDefinitionBuilder missing(String kind) {
        return json(
                404,
                """
                {"error": {"type": "invalid_request_error", "code": "resource_missing",
                 "message": "No such %s"}}
                """
                        .formatted(kind));
    }

    private static ResponseDefinitionBuilder json(int status, String body) {
        return aResponse()
                .withStatus(status)
                .withHeader("Content-Type", "application/json")
                .withBody(body);
    }
}
