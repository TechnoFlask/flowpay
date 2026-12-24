package io.github.technoflask.flowpay.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.e2e.Customers.Customer;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** A Customer's Wallet, and P2P Transfers between Wallets, on wallet-service. */
final class Wallets {

    private Wallets() {}

    static BigDecimal mainBalance(Customer customer) {
        return new BigDecimal(mine(customer).get("mainBalance").get("amount").asString());
    }

    /** The Handle others send to. */
    static String handle(Customer customer) {
        return mine(customer).get("handle").asString();
    }

    /** Sends an INR Transfer; it completes at once (201 COMPLETED) or the test fails. */
    static JsonNode send(Customer from, String recipientHandle, String amount) {
        Http.Response response = attempt(from, recipientHandle, amount);
        assertThat(response.status()).as("POST /v1/transfers: %s", response.body()).isEqualTo(201);
        assertThat(response.body().get("status").asString()).isEqualTo("COMPLETED");
        return response.body();
    }

    /** Tries an INR Transfer, whatever the answer: a Declined one is 422 and still recorded. */
    static Http.Response attempt(Customer from, String recipientHandle, String amount) {
        return Http.postJson(
                Stack.WALLET + "/v1/transfers",
                from.token(),
                """
                {"recipientHandle": "%s", "amount": "%s", "currency": "INR", "note": "e2e"}
                """
                        .formatted(recipientHandle, amount),
                Map.of("Idempotency-Key", UUID.randomUUID().toString()));
    }

    private static JsonNode mine(Customer customer) {
        Http.Response wallet = Http.get(Stack.WALLET + "/v1/wallets/me", customer.token());
        assertThat(wallet.status()).isEqualTo(200);
        return wallet.body();
    }
}
