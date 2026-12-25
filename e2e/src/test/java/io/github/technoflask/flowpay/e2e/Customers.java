package io.github.technoflask.flowpay.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * A new Customer with an OPEN Wallet, the way a person gets one: registered in Keycloak (the
 * realm's default role makes them a {@code customer}), KYC submitted to kyc-service, the Wallet
 * provisioned by wallet-service from kyc-service's event through Debezium and Kafka.
 */
final class Customers {

    private Customers() {}

    /** A Customer: what they log in with, and an access token for calling services directly. */
    record Customer(String email, String password, String token) {}

    static Customer withOpenWallet() {
        String email = "e2e-" + UUID.randomUUID() + "@flowpay.local";
        String password = UUID.randomUUID().toString();
        Keycloak.register(email, password);
        Customer customer = new Customer(email, password, Keycloak.token(email, password));

        Http.Response kyc =
                Http.postJson(
                        Stack.KYC + "/v1/kyc/applications",
                        customer.token(),
                        """
                        {"legalName": "Asha Rao", "dateOfBirth": "1990-04-12", "pan": "%s"}
                        """
                                .formatted(pan()),
                        Map.of());
        assertThat(kyc.status()).as("KYC submitted: %s", kyc.body()).isEqualTo(201);
        await().atMost(Duration.ofSeconds(60))
                .pollInterval(Duration.ofSeconds(1))
                .until(
                        () -> {
                            Http.Response wallet =
                                    Http.get(Stack.WALLET + "/v1/wallets/me", customer.token());
                            return wallet.status() == 200
                                    && wallet.body().get("status").asString().equals("OPEN");
                        });
        return customer;
    }

    /**
     * An individual's PAN the simulated Identity Registry verifies: digits not 0000 or 9999, last
     * letter not Z.
     */
    private static String pan() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        StringBuilder pan = new StringBuilder();
        for (int i = 0; i < 3; i++) {
            pan.append((char) ('A' + random.nextInt(26)));
        }
        // The 4th letter is the holder's type: P, an individual.
        pan.append('P').append((char) ('A' + random.nextInt(26)));
        pan.append(String.format("%04d", 1 + random.nextInt(9998)));
        pan.append((char) ('A' + random.nextInt(25)));
        return pan.toString();
    }
}
