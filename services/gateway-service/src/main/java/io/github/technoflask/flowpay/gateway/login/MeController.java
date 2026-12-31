package io.github.technoflask.flowpay.gateway.login;

import io.github.technoflask.flowpay.platform.authz.StaffRole;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Tells the web app who is logged in. Its session cookie says nothing it can read, so it asks here
 * when it loads. The gateway answers itself: it holds the session, and no service knows of one.
 */
@RestController
class MeController {

    private final Duration longestLogin;

    MeController(@Value("${flowpay.gateway.longest-login}") Duration longestLogin) {
        this.longestLogin = longestLogin;
    }

    /** For browser sessions only. A caller with a token of its own can read it, and gets a 404. */
    @GetMapping(path = "/api/v1/me", headers = "!Authorization")
    Me me(@AuthenticationPrincipal OidcUser login) {
        // Always there: LongestLogin ends a login without it.
        Instant passwordEntered = Objects.requireNonNull(login.getAuthenticatedAt());
        return new Me(
                login.getName(),
                login.getFullName(),
                staffRoles(login),
                passwordEntered.plus(longestLogin));
    }

    /**
     * Only these: Keycloak gives everyone a few roles of its own, which mean nothing to the app.
     */
    private static List<String> staffRoles(OidcUser login) {
        return Arrays.stream(StaffRole.values())
                .map(StaffRole::role)
                .filter(
                        role ->
                                login.getAuthorities()
                                        .contains(new SimpleGrantedAuthority("ROLE_" + role)))
                .toList();
    }
}
