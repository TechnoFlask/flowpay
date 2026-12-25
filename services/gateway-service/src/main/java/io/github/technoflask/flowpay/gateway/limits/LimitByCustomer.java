package io.github.technoflask.flowpay.gateway.limits;

import io.github.technoflask.flowpay.gateway.limits.RequestsPerMinute.Limit;
import io.github.technoflask.flowpay.gateway.limits.TooManyRequestsHandler.TooManyRequestsException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Limits a logged-in Customer, however they logged in: a browser session and a bearer token share
 * one count. Runs inside Spring Security, once the token or session has been checked. An id read
 * before that could be made up, to get a fresh count or to use up someone else's.
 *
 * <p>A request with no login passes: {@link LimitByAddress} counts those.
 */
@RequiredArgsConstructor
class LimitByCustomer extends OncePerRequestFilter {

    private static final Set<String> READS = Set.of("GET", "HEAD", "OPTIONS");

    private static final RequestMatcher START_TRANSFER = post("/api/v1/transfers");
    private static final RequestMatcher START_TOP_UP = post("/api/v1/top-ups");

    private final RequestCounts counts;
    private final HandlerExceptionResolver exceptionResolver;

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication caller = SecurityContextHolder.getContext().getAuthentication();
        if (caller != null && !(caller instanceof AnonymousAuthenticationToken)) {
            // The token's sub: the Customer ID.
            Duration wait = counts.count(limitFor(request), caller.getName());
            if (wait.isPositive()) {
                exceptionResolver.resolveException(
                        request, response, null, new TooManyRequestsException(wait));
                return;
            }
        }
        chain.doFilter(request, response);
    }

    private static Limit limitFor(HttpServletRequest request) {
        if (START_TRANSFER.matches(request)) {
            return Limit.TRANSFERS;
        }
        if (START_TOP_UP.matches(request)) {
            return Limit.TOP_UPS;
        }
        return READS.contains(request.getMethod()) ? Limit.READS : Limit.OTHER_WRITES;
    }

    private static RequestMatcher post(String path) {
        return PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, path);
    }
}
