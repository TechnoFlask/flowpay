package io.github.technoflask.flowpay.gateway.login;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/**
 * Where the realm is, and the gateway's secret with it. The two addresses differ in Docker: a
 * browser can't resolve {@code keycloak:8080}. The endpoints are built from them rather than
 * fetched, so the gateway starts, and serves callers with a token, while Keycloak is down.
 *
 * @param publicUrl for the browser; also the issuer in every token
 * @param internalUrl for the gateway's own calls
 */
@ConfigurationProperties("flowpay.gateway.keycloak")
record KeycloakRealm(String publicUrl, String internalUrl, String clientSecret) {

    private static final String PROTOCOL = "/protocol/openid-connect";

    KeycloakRealm {
        requireSet("public-url", publicUrl);
        requireSet("internal-url", internalUrl);
        requireSet("client-secret", clientSecret);
    }

    String loginPage() {
        return publicUrl + PROTOCOL + "/auth";
    }

    String tokenEndpoint() {
        return internalUrl + PROTOCOL + "/token";
    }

    String signingKeys() {
        return internalUrl + PROTOCOL + "/certs";
    }

    String logoutEndpoint() {
        return internalUrl + PROTOCOL + "/logout";
    }

    /** Without the secret, which a record prints by default. */
    @Override
    public String toString() {
        return "KeycloakRealm[publicUrl=" + publicUrl + ", internalUrl=" + internalUrl + "]";
    }

    private static void requireSet(String name, String value) {
        if (!StringUtils.hasText(value)) {
            throw new IllegalArgumentException("flowpay.gateway.keycloak." + name + " is unset");
        }
    }
}
