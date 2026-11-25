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
 *
 * <p>Tokens come from a public client with the password grant, {@code flowpay-e2e}, which this
 * creates in the throwaway stack's Keycloak at runtime; the realm file never has it.
 */
final class Customers {

    private static final String CLIENT = "flowpay-e2e";

    /** infra/.env.example's KEYCLOAK_ADMIN_PASSWORD. */
    private static final String ADMIN_PASSWORD = "admin";

    private static boolean clientCreated;

    private Customers() {}

    /** A signed-in Customer: their access token. */
    record Customer(String token) {}

    static Customer withOpenWallet() {
        String email = "e2e-" + UUID.randomUUID() + "@flowpay.local";
        String password = UUID.randomUUID().toString();
        register(email, password);
        Customer customer = new Customer(token(email, password));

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

    private static synchronized void ensureClient(String admin) {
        if (clientCreated) {
            return;
        }
        Http.Response created =
                Http.postJson(
                        Stack.KEYCLOAK + "/admin/realms/flowpay/clients",
                        admin,
                        """
                        {"clientId": "%s", "publicClient": true, "directAccessGrantsEnabled": true,
                         "standardFlowEnabled": false}
                        """
                                .formatted(CLIENT),
                        Map.of());
        assertThat(created.status()).as("e2e client").isIn(201, 409);
        clientCreated = true;
    }

    private static void register(String email, String password) {
        String admin = adminToken();
        ensureClient(admin);
        Http.Response user =
                Http.postJson(
                        Stack.KEYCLOAK + "/admin/realms/flowpay/users",
                        admin,
                        """
                        {"username": "%s", "email": "%s", "enabled": true, "emailVerified": true,
                         "firstName": "Asha", "lastName": "Rao",
                         "credentials": [{"type": "password", "value": "%s", "temporary": false}]}
                        """
                                .formatted(email, email, password),
                        Map.of());
        assertThat(user.status()).as("user registered").isEqualTo(201);
    }

    private static String adminToken() {
        Http.Response response =
                Http.postForm(
                        Stack.KEYCLOAK + "/realms/master/protocol/openid-connect/token",
                        Map.of(
                                "grant_type", "password",
                                "client_id", "admin-cli",
                                "username", "admin",
                                "password", ADMIN_PASSWORD),
                        "");
        assertThat(response.status()).as("admin token").isEqualTo(200);
        return response.body().get("access_token").asString();
    }

    private static String token(String email, String password) {
        Http.Response response =
                Http.postForm(
                        Stack.KEYCLOAK + "/realms/flowpay/protocol/openid-connect/token",
                        Map.of(
                                "grant_type", "password",
                                "client_id", CLIENT,
                                "username", email,
                                "password", password,
                                "scope", "openid"),
                        "");
        assertThat(response.status()).as("customer token").isEqualTo(200);
        return response.body().get("access_token").asString();
    }
}
