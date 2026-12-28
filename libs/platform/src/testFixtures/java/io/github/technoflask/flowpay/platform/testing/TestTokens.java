package io.github.technoflask.flowpay.platform.testing;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * A stand-in for the Keycloak {@code flowpay} realm: serves OIDC discovery and the JWKS over HTTP
 * and signs ES256 access tokens shaped like Keycloak's. Services find their keys through {@code
 * issuer-uri} discovery, so the tests go through Boot's real {@code JwtDecoder} and its validators.
 */
public final class TestTokens {

    /** What Keycloak puts in every access token meant for FlowPay's services. */
    private static final String AUDIENCE = "flowpay-api";

    private static final String REALM_PATH = "/realms/flowpay";

    private final ECKey signingKey = generateKey();
    private final HttpServer server;
    private final String issuer;

    public TestTokens() {
        try {
            server =
                    HttpServer.create(
                            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        issuer = "http://localhost:" + server.getAddress().getPort() + REALM_PATH;
        String discovery =
                """
                {"issuer": "%s", "jwks_uri": "%s/protocol/openid-connect/certs"}
                """
                        .formatted(issuer, issuer);
        String jwks = new JWKSet(signingKey.toPublicJWK()).toString();
        server.createContext(
                REALM_PATH + "/.well-known/openid-configuration",
                exchange -> respond(exchange, discovery));
        server.createContext(
                REALM_PATH + "/protocol/openid-connect/certs", exchange -> respond(exchange, jwks));
        server.start();
    }

    public String issuer() {
        return issuer;
    }

    /** Adds an endpoint to the stand-in, such as {@code /protocol/openid-connect/token}. */
    public void serve(String pathInRealm, HttpHandler handler) {
        server.createContext(REALM_PATH + pathInRealm, handler);
    }

    /** A customer's token; {@code customizer} can override any claim. */
    public String token(UUID customerId, Consumer<JWTClaimsSet.Builder> customizer) {
        return sign(signingKey, claims(customerId.toString(), customizer));
    }

    public String token(UUID customerId) {
        return token(customerId, claims -> {});
    }

    public String tokenWithSubject(String subject) {
        return sign(signingKey, claims(subject, claims -> {}));
    }

    /** Same key ID as the realm's key, different key material. */
    public String tokenSignedByAnotherKey(UUID customerId) {
        return sign(generateKey(), claims(customerId.toString(), claims -> {}));
    }

    public static Consumer<JWTClaimsSet.Builder> roles(String... roles) {
        return claims -> claims.claim("realm_access", Map.of("roles", List.of(roles)));
    }

    private JWTClaimsSet claims(String subject, Consumer<JWTClaimsSet.Builder> customizer) {
        Instant now = Instant.now();
        JWTClaimsSet.Builder claims =
                new JWTClaimsSet.Builder()
                        .issuer(issuer)
                        .subject(subject)
                        .audience(AUDIENCE)
                        .issueTime(Date.from(now))
                        .expirationTime(Date.from(now.plusSeconds(300)))
                        .claim(
                                "realm_access",
                                Map.of("roles", List.of("customer", "default-roles-flowpay")));
        customizer.accept(claims);
        return claims.build();
    }

    private static String sign(ECKey key, JWTClaimsSet claims) {
        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.ES256).keyID(key.getKeyID()).build();
        SignedJWT jwt = new SignedJWT(header, claims);
        try {
            jwt.sign(new ECDSASigner(key));
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
        return jwt.serialize();
    }

    private static ECKey generateKey() {
        try {
            return new ECKeyGenerator(Curve.P_256)
                    .keyID("flowpay-test")
                    .keyUse(KeyUse.SIGNATURE)
                    .algorithm(JWSAlgorithm.ES256)
                    .generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void respond(HttpExchange exchange, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, body.length);
        try (var out = exchange.getResponseBody()) {
            out.write(body);
        }
    }
}
