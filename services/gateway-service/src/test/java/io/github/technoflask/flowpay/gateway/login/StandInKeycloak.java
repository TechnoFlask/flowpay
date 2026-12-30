package io.github.technoflask.flowpay.gateway.login;

import com.nimbusds.jwt.JWTClaimsSet;
import com.sun.net.httpserver.HttpExchange;
import io.github.technoflask.flowpay.platform.testing.TestTokens;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Keycloak's side of a login, on {@link TestTokens}' realm. The login page signs the user in at
 * once and sends the browser back with a code; the token endpoint redeems a code once, and only
 * with the client's secret and the PKCE verifier that belongs to it.
 */
final class StandInKeycloak {

    static final String SECRET = "test-secret";

    private static final String BASIC =
            "Basic "
                    + Base64.getEncoder()
                            .encodeToString(
                                    ("flowpay-gateway:" + SECRET).getBytes(StandardCharsets.UTF_8));

    /** What the token endpoint does with a refresh token. */
    enum Refresh {
        WORKS,
        REFUSED,
        BREAKS
    }

    private record Login(
            String challenge, String nonce, UUID user, String role, Instant passwordEntered) {}

    private final TestTokens tokens;
    private final Map<String, Login> codes = new ConcurrentHashMap<>();
    private final Map<String, Login> refreshTokens = new ConcurrentHashMap<>();

    final List<String> accessTokens = new CopyOnWriteArrayList<>();
    final List<String> loggedOut = new CopyOnWriteArrayList<>();
    volatile Refresh refresh = Refresh.WORKS;

    /** Spring refreshes a token in its last minute, so 30 means at the next request. */
    volatile int accessTokenSeconds = 300;

    volatile String role = "customer";

    volatile Duration passwordEnteredAgo = Duration.ZERO;

    private static final Map<TestTokens, StandInKeycloak> STARTED = new ConcurrentHashMap<>();

    /** One per realm: a path can be served only once, and every test class shares the realm. */
    static StandInKeycloak on(TestTokens tokens) {
        return STARTED.computeIfAbsent(tokens, StandInKeycloak::new);
    }

    private StandInKeycloak(TestTokens tokens) {
        this.tokens = tokens;
        tokens.serve("/protocol/openid-connect/auth", this::loginPage);
        tokens.serve("/protocol/openid-connect/token", this::token);
        tokens.serve("/protocol/openid-connect/logout", this::logout);
    }

    void reset() {
        accessTokens.clear();
        loggedOut.clear();
        refresh = Refresh.WORKS;
        accessTokenSeconds = 300;
        role = "customer";
        passwordEnteredAgo = Duration.ZERO;
    }

    String latestAccessToken() {
        return accessTokens.getLast();
    }

    private void loginPage(HttpExchange exchange) throws IOException {
        MultiValueMap<String, String> query = parameters(exchange.getRequestURI().getRawQuery());
        String code = UUID.randomUUID().toString();
        codes.put(
                code,
                new Login(
                        query.getFirst("code_challenge"),
                        query.getFirst("nonce"),
                        UUID.randomUUID(),
                        role,
                        Instant.now().minus(passwordEnteredAgo)));
        URI back =
                UriComponentsBuilder.fromUriString(query.getFirst("redirect_uri"))
                        .queryParam("state", "{state}")
                        .queryParam("code", code)
                        .encode()
                        .buildAndExpand(query.getFirst("state"))
                        .toUri();
        exchange.getResponseHeaders().set("Location", back.toString());
        answer(exchange, 302, "");
    }

    private void token(HttpExchange exchange) throws IOException {
        MultiValueMap<String, String> form = form(exchange);
        if (!BASIC.equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
            answer(exchange, 401, "{\"error\": \"invalid_client\"}");
            return;
        }
        boolean refreshing = "refresh_token".equals(form.getFirst("grant_type"));
        if (refreshing && refresh == Refresh.BREAKS) {
            answer(exchange, 500, "{}");
            return;
        }
        Login login =
                refreshing
                        ? refreshTokens.get(form.getFirst("refresh_token"))
                        : codes.remove(form.getFirst("code"));
        boolean refused =
                login == null
                        || (refreshing && refresh == Refresh.REFUSED)
                        || (!refreshing
                                && !challenge(form.getFirst("code_verifier"))
                                        .equals(login.challenge()));
        if (refused) {
            answer(exchange, 400, "{\"error\": \"invalid_grant\"}");
            return;
        }
        String accessToken =
                tokens.token(
                        login.user(),
                        claims -> {
                            TestTokens.roles(login.role()).accept(claims);
                            claims.jwtID(UUID.randomUUID().toString());
                        });
        String idToken = tokens.token(login.user(), claims -> idToken(claims, login));
        String refreshToken = UUID.randomUUID().toString();
        refreshTokens.put(refreshToken, login);
        accessTokens.add(accessToken);
        answer(
                exchange,
                200,
                """
                {"token_type": "Bearer", "access_token": "%s", "expires_in": %d,
                 "refresh_token": "%s", "id_token": "%s", "scope": "openid"}
                """
                        .formatted(accessToken, accessTokenSeconds, refreshToken, idToken));
    }

    private void logout(HttpExchange exchange) throws IOException {
        loggedOut.add(form(exchange).getFirst("refresh_token"));
        answer(exchange, 204, "");
    }

    private static void idToken(JWTClaimsSet.Builder claims, Login login) {
        claims.audience("flowpay-gateway")
                .claim("nonce", login.nonce())
                .claim("auth_time", login.passwordEntered().getEpochSecond())
                .claim("name", "Casey Customer")
                .claim("realm_access", null)
                .claim("typ", "ID");
    }

    private static String challenge(String verifier) {
        try {
            byte[] hash =
                    MessageDigest.getInstance("SHA-256")
                            .digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static MultiValueMap<String, String> form(HttpExchange exchange) throws IOException {
        return parameters(
                new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
    }

    private static MultiValueMap<String, String> parameters(String encoded) {
        MultiValueMap<String, String> decoded = new LinkedMultiValueMap<>();
        UriComponentsBuilder.newInstance()
                .query(encoded)
                .build()
                .getQueryParams()
                .forEach(
                        (name, values) ->
                                values.forEach(
                                        value ->
                                                decoded.add(
                                                        name,
                                                        URLDecoder.decode(
                                                                value, StandardCharsets.UTF_8))));
        return decoded;
    }

    private static void answer(HttpExchange exchange, int status, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        try (exchange) {
            exchange.getResponseBody().write(body);
        }
    }
}
