package io.github.technoflask.flowpay.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.technoflask.flowpay.e2e.Customers.Customer;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Card top-ups as a Customer starts them, and Stripe's side of paying one (StripeFake). */
final class TopUps {

    /** How long a paid top-up takes to fund the Wallet: webhook, workflow, wallet-service. */
    static final Duration FUNDING = Duration.ofSeconds(30);

    private TopUps() {}

    record TopUp(UUID id, String clientSecret, String amount) {

        String paymentIntentId() {
            return clientSecret.substring(0, clientSecret.indexOf("_secret_"));
        }

        /** The amount in paise, as Stripe counts it. */
        long minorUnits() {
            return new BigDecimal(amount).movePointRight(2).longValueExact();
        }
    }

    /** Starts an INR top-up: 201, waiting for the Customer to pay. */
    static TopUp start(Customer customer, String amount) {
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
                response.body().get("clientSecret").asString(),
                amount);
    }

    /** Starts a top-up, has Stripe say it was paid, and waits until it is FUNDED. */
    static TopUp funded(Customer customer, String amount) {
        TopUp topUp = start(customer, amount);
        assertThat(StripeFake.deliver(paidEvent(topUp))).isEqualTo(200);
        awaitState(customer, topUp, "FUNDED", FUNDING);
        return topUp;
    }

    /** Stripe's paid event for this top-up's PaymentIntent, for its whole amount. */
    static String paidEvent(TopUp topUp) {
        return StripeFake.paymentSucceeded(topUp.paymentIntentId(), topUp.id(), topUp.minorUnits());
    }

    static JsonNode read(Customer customer, TopUp topUp) {
        Http.Response response =
                Http.get(Stack.PAYMENT + "/v1/top-ups/" + topUp.id(), customer.token());
        assertThat(response.status()).isEqualTo(200);
        return response.body();
    }

    static void awaitState(Customer customer, TopUp topUp, String state, Duration within) {
        await().atMost(within)
                .pollInterval(Duration.ofSeconds(1))
                .untilAsserted(
                        () ->
                                assertThat(read(customer, topUp).get("state").asString())
                                        .isEqualTo(state));
    }

    /** wallet-service's side of the top-up: its Funding. */
    static JsonNode funding(Customer customer, TopUp topUp) {
        Http.Response response =
                Http.get(Stack.WALLET + "/v1/fundings/" + topUp.id(), customer.token());
        assertThat(response.status()).isEqualTo(200);
        return response.body();
    }
}
