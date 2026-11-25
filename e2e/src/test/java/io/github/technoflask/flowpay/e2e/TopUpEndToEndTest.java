package io.github.technoflask.flowpay.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.technoflask.flowpay.e2e.Customers.Customer;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.JsonNode;

/**
 * Card top-ups across the real services (#56, S-25.4, S-25.6): payment-service and wallet-service
 * in containers, a real Temporal server between them, Postgres, Kafka, Debezium, Keycloak and
 * notification-service; only Stripe is fake (WireMock behind the real Stripe SDK, and webhooks the
 * test signs). What the per-service tests can't show: the services, the workflow engine and the
 * Stripe adapter working together.
 */
@ExtendWith(Stack.class)
class TopUpEndToEndTest {

    private static final Duration FUNDING = Duration.ofSeconds(30);

    @Test
    void aPaidTopUpFundsTheWalletExactlyOnce() {
        Customer asha = Customers.withOpenWallet();
        BigDecimal before = mainBalance(asha);

        TopUp topUp = start(asha, "100.00");
        assertThat(StripeFake.paymentIntentsCreatedFor(topUp.id())).isEqualTo(1);

        String event = webhookFor(topUp);
        assertThat(StripeFake.deliver(event)).isEqualTo(200);
        awaitState(asha, topUp, "FUNDED", FUNDING);
        // Stripe resends: the same event again moves nothing.
        assertThat(StripeFake.deliver(event)).isEqualTo(200);

        assertThat(funding(asha, topUp).get("status").asString()).isEqualTo("COMPLETED");
        assertThat(mainBalance(asha)).isEqualByComparingTo(before.add(new BigDecimal("100.00")));
    }

    /**
     * A decline happens between the Customer and Stripe; nothing reaches us. The Top-up keeps
     * waiting with the same PaymentIntent, and the retry's success funds it once.
     */
    @Test
    void aDeclineChangesNothingAndTheRetryFundsOnce() throws InterruptedException {
        Customer ravi = Customers.withOpenWallet();
        BigDecimal before = mainBalance(ravi);
        TopUp topUp = start(ravi, "100.00");

        Thread.sleep(3_000); // the declined attempt, invisible to FlowPay
        JsonNode waiting = read(ravi, topUp);
        assertThat(waiting.get("state").asString()).isEqualTo("AWAITING_PAYMENT");
        assertThat(waiting.get("clientSecret").asString()).isEqualTo(topUp.clientSecret());
        assertThat(funding(ravi, topUp).get("status").asString()).isEqualTo("PENDING");
        assertThat(mainBalance(ravi)).isEqualByComparingTo(before);

        assertThat(StripeFake.deliver(webhookFor(topUp))).isEqualTo(200);
        awaitState(ravi, topUp, "FUNDED", FUNDING);

        assertThat(StripeFake.paymentIntentsCreatedFor(topUp.id())).isEqualTo(1);
        assertThat(mainBalance(ravi)).isEqualByComparingTo(before.add(new BigDecimal("100.00")));
    }

    /** Nobody pays: after the window, Stripe is asked to cancel, then the Funding is released. */
    @Test
    void anUnpaidTopUpIsCancelledAfterThePaymentWindow() {
        Customer meera = Customers.withOpenWallet();
        TopUp topUp = start(meera, "100.00");

        awaitState(meera, topUp, "CANCELLED", Stack.PAYMENT_WINDOW.plusSeconds(45));

        assertThat(funding(meera, topUp).get("status").asString()).isEqualTo("CANCELLED");
        assertThat(
                        StripeFake.requestsTo(
                                "POST",
                                "/v1/payment_intents/" + topUp.paymentIntentId() + "/cancel"))
                .isEqualTo(1);
        assertThat(read(meera, topUp).get("clientSecret").isNull()).isTrue();
    }

    record TopUp(UUID id, String clientSecret) {

        String paymentIntentId() {
            return clientSecret.substring(0, clientSecret.indexOf("_secret_"));
        }
    }

    private static TopUp start(Customer customer, String amount) {
        Http.Response response =
                Http.postJson(
                        Stack.PAYMENT + "/v1/top-ups",
                        customer.token(),
                        """
                        {"amount": "%s", "currency": "INR"}
                        """
                                .formatted(amount),
                        Map.of("Idempotency-Key", UUID.randomUUID().toString()));
        assertThat(response.status()).as("POST /v1/top-ups: %s", response.body()).isEqualTo(201);
        assertThat(response.body().get("state").asString()).isEqualTo("AWAITING_PAYMENT");
        return new TopUp(
                UUID.fromString(response.body().get("id").asString()),
                response.body().get("clientSecret").asString());
    }

    /** The paid event for this top-up's PaymentIntent: ₹100 in paise. */
    private static String webhookFor(TopUp topUp) {
        return StripeFake.paymentSucceeded(topUp.paymentIntentId(), topUp.id(), 10_000);
    }

    private static JsonNode read(Customer customer, TopUp topUp) {
        Http.Response response =
                Http.get(Stack.PAYMENT + "/v1/top-ups/" + topUp.id(), customer.token());
        assertThat(response.status()).isEqualTo(200);
        return response.body();
    }

    private static void awaitState(Customer customer, TopUp topUp, String state, Duration within) {
        await().atMost(within)
                .pollInterval(Duration.ofSeconds(1))
                .untilAsserted(
                        () ->
                                assertThat(read(customer, topUp).get("state").asString())
                                        .isEqualTo(state));
    }

    private static JsonNode funding(Customer customer, TopUp topUp) {
        Http.Response response =
                Http.get(Stack.WALLET + "/v1/fundings/" + topUp.id(), customer.token());
        assertThat(response.status()).isEqualTo(200);
        return response.body();
    }

    private static BigDecimal mainBalance(Customer customer) {
        Http.Response wallet = Http.get(Stack.WALLET + "/v1/wallets/me", customer.token());
        return new BigDecimal(wallet.body().get("mainBalance").get("amount").asString());
    }
}
