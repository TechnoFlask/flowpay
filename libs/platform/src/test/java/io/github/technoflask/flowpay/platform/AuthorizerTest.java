package io.github.technoflask.flowpay.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.technoflask.flowpay.platform.authz.Environment;
import io.github.technoflask.flowpay.platform.authz.Subject;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * How the Authorizer builds what policies decide on. {@code enforce} and {@code decide} are tested
 * end to end once the first feature adds an {@code Action}.
 */
class AuthorizerTest {

    private static final Instant NOW = Instant.parse("2026-10-21T10:00:00Z");

    private final Authorizer authorizer = new Authorizer(Clock.fixed(NOW, ZoneOffset.UTC));

    @AfterEach
    void clearRequestState() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void subjectIsTheTokensSubWithItsRealmRoles() {
        UUID customerId = UUID.randomUUID();
        authenticate(customerId, "ROLE_ops", "ROLE_customer", "SCOPE_profile");

        assertThat(Authorizer.currentSubject())
                .isEqualTo(new Subject(customerId, Set.of("ops", "customer")));
    }

    @Test
    void withoutABearerTokenThereIsNoSubject() {
        assertThatThrownBy(Authorizer::currentSubject)
                .isInstanceOf(AuthenticationCredentialsNotFoundException.class);
    }

    @Test
    void environmentCarriesTheClocksTimeAndTheClientIp() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("203.0.113.7");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        assertThat(authorizer.currentEnvironment()).isEqualTo(new Environment(NOW, "203.0.113.7"));
    }

    @Test
    void outsideAnHttpRequestThereIsNoClientIp() {
        assertThat(authorizer.currentEnvironment()).isEqualTo(new Environment(NOW, null));
    }

    private static void authenticate(UUID customerId, String... authorities) {
        Jwt jwt =
                Jwt.withTokenValue("token")
                        .header("alg", "ES256")
                        .subject(customerId.toString())
                        .build();
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new JwtAuthenticationToken(
                                jwt, AuthorityUtils.createAuthorityList(authorities)));
    }
}
