package io.github.technoflask.flowpay.wallet;

import java.util.UUID;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * The caller the {@code Authorizer} reads, for tests that call a use case without going through
 * HTTP: a validated token whose {@code sub} is the Customer.
 */
public final class TestCallers {

    private TestCallers() {}

    public static void signIn(UUID customerId) {
        Jwt jwt =
                Jwt.withTokenValue("token")
                        .header("alg", "ES256")
                        .subject(customerId.toString())
                        .build();
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new JwtAuthenticationToken(jwt, AuthorityUtils.createAuthorityList()));
    }

    public static void signOut() {
        SecurityContextHolder.clearContext();
    }
}
