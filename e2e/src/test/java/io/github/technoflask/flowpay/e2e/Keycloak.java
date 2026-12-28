package io.github.technoflask.flowpay.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

/**
 * The test's way into the throwaway stack's Keycloak: registering users through the admin API, and
 * signing anyone in.
 *
 * <p>Tokens come from a public client with the password grant, {@code flowpay-e2e}, which this
 * creates at runtime; the realm file never has it.
 */
final class Keycloak {

    private static final String CLIENT = "flowpay-e2e";

    /** infra/.env.example's KEYCLOAK_ADMIN_PASSWORD (the master realm's admin, not FlowPay's). */
    private static final String MASTER_ADMIN_PASSWORD = "admin";

    private static boolean clientCreated;

    private Keycloak() {}

    /** Registers a user in the flowpay realm; the realm's default role makes them a Customer. */
    static void register(String email, String password) {
        String admin = masterAdminToken();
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

    /** A flowpay-realm user's access token. */
    static String token(String username, String password) {
        ensureClient(masterAdminToken());
        Http.Response response =
                Http.postForm(
                        Stack.KEYCLOAK + "/realms/flowpay/protocol/openid-connect/token",
                        Map.of(
                                "grant_type", "password",
                                "client_id", CLIENT,
                                "username", username,
                                "password", password,
                                "scope", "openid"),
                        "");
        assertThat(response.status()).as("token for %s", username).isEqualTo(200);
        return response.body().get("access_token").asString();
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
                         "standardFlowEnabled": false,
                         "protocolMappers": [
                           {"name": "flowpay-api audience", "protocol": "openid-connect",
                            "protocolMapper": "oidc-audience-mapper",
                            "config": {"included.custom.audience": "flowpay-api",
                                       "access.token.claim": "true"}}]}
                        """
                                .formatted(CLIENT),
                        Map.of());
        assertThat(created.status()).as("e2e client").isIn(201, 409);
        clientCreated = true;
    }

    private static String masterAdminToken() {
        Http.Response response =
                Http.postForm(
                        Stack.KEYCLOAK + "/realms/master/protocol/openid-connect/token",
                        Map.of(
                                "grant_type", "password",
                                "client_id", "admin-cli",
                                "username", "admin",
                                "password", MASTER_ADMIN_PASSWORD),
                        "");
        assertThat(response.status()).as("master admin token").isEqualTo(200);
        return response.body().get("access_token").asString();
    }
}
