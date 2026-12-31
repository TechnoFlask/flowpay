package io.github.technoflask.flowpay.gateway.login;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.logout.LogoutHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;

/**
 * Sends the browser back to the app after a login that failed, and ends the login it already had.
 *
 * <p>With the back button, someone can reach Keycloak's page again while logged in, and enter
 * another account there. That login fails: its link was used before, or Keycloak still knows the
 * first login. Left alone, they would then be in the first account while believing they are in the
 * second, and pay from the wrong Wallet.
 *
 * <p>The cost: going back is sometimes enough to be logged out, because it looks the same from
 * here. And a link from another site can end someone's login, but do nothing else.
 */
@RequiredArgsConstructor
class FailedLogin implements AuthenticationFailureHandler {

    private static final String NOBODY_WAS_LOGGED_IN = "/?login=failed";
    private static final String OLD_LOGIN_ENDED = "/?login=old-one-ended";

    private final LogoutHandler logout;
    private final SecurityContextRepository logins = new HttpSessionSecurityContextRepository();

    @Override
    public void onAuthenticationFailure(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthenticationException failure)
            throws IOException {
        // From the session: Spring has already cleared SecurityContextHolder.
        @Nullable Authentication oldLogin =
                logins.loadDeferredContext(request).get().getAuthentication();
        if (oldLogin == null) {
            response.sendRedirect(NOBODY_WAS_LOGGED_IN);
            return;
        }
        logout.logout(request, response, oldLogin);
        response.sendRedirect(OLD_LOGIN_ENDED);
    }
}
