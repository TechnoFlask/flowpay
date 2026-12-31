package io.github.technoflask.flowpay.gateway.login;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.LogoutHandler;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Ends a login this long after the user last did something. The request then goes on without a
 * session and gets its 401.
 *
 * <p>Tomcat's own session timeout can't do this alone: it restarts with every request, and an open
 * tab reconnects to the event stream every few minutes with nobody there. Here the stream doesn't
 * count, and neither does what the web app loads by itself. Tomcat's still cleans up after browsers
 * that are gone.
 */
@RequiredArgsConstructor
class IdleLogin extends OncePerRequestFilter {

    private static final String LAST_ACTIVE = IdleLogin.class.getName() + ".lastActive";

    private static final RequestMatcher EVENT_STREAM =
            PathPatternRequestMatcher.withDefaults().matcher("/api/v1/events");

    /** Safe to believe: a false one only ends the sender's own login sooner. */
    private static final String IN_BACKGROUND = "X-Background";

    private final Duration limit;
    private final Clock clock;
    private final LogoutHandler logout;

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication user = SecurityContextHolder.getContext().getAuthentication();
        HttpSession session = request.getSession(false);
        if (user != null && session != null) {
            Instant now = clock.instant();
            @Nullable Instant lastActive = (Instant) session.getAttribute(LAST_ACTIVE);
            if (lastActive != null && now.isAfter(lastActive.plus(limit))) {
                logout.logout(request, response, user);
            } else if (lastActive == null || byTheUser(request)) {
                session.setAttribute(LAST_ACTIVE, now);
            }
        }
        chain.doFilter(request, response);
    }

    private static boolean byTheUser(HttpServletRequest request) {
        return !EVENT_STREAM.matches(request) && request.getHeader(IN_BACKGROUND) == null;
    }
}
