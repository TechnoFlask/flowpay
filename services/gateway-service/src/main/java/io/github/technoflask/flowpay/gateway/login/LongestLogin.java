package io.github.technoflask.flowpay.gateway.login;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.authentication.logout.LogoutHandler;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Ends a login this long after the password was entered, however active it is, so a stolen cookie
 * doesn't work forever. The request then goes on without a session and gets its 401.
 *
 * <p>Keycloak has such a limit too, but there a new login in the same browser continues the old
 * session and its clock: logging in again at minute 55 would last 5 minutes.
 */
@RequiredArgsConstructor
class LongestLogin extends OncePerRequestFilter {

    private final Duration limit;
    private final LogoutHandler logout;

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication user = SecurityContextHolder.getContext().getAuthentication();
        if (user != null && user.getPrincipal() instanceof OidcUser login && isOver(login)) {
            logout.logout(request, response, user);
        }
        chain.doFilter(request, response);
    }

    /** The ID token's {@code auth_time}, which stays the same when tokens are refreshed. */
    private boolean isOver(OidcUser login) {
        @Nullable Instant passwordEntered = login.getAuthenticatedAt();
        return passwordEntered == null || Instant.now().isAfter(passwordEntered.plus(limit));
    }
}
