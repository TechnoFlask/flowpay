package io.github.technoflask.flowpay.gateway.limits;

import io.github.technoflask.flowpay.gateway.limits.RequestsPerMinute.Limit;
import io.github.technoflask.flowpay.gateway.limits.TooManyRequestsHandler.TooManyRequestsException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Limits callers we can't name yet, by their network address. Runs before Spring Security, which
 * answers a login start or a missing login itself, so nothing after it would see those requests.
 * After the request log, so refusals are logged.
 *
 * <ul>
 *   <li>Stripe's webhooks have their own count. A stranger's fakes use up only the stranger's.
 *   <li>A browser that is logged in passes, whatever its address has used up: many people can share
 *       one. {@link LimitByCustomer} counts it.
 *   <li>A caller with an {@code Authorization} header is counted only when the token was refused,
 *       because only checking it tells. Once an address is over, its tokens aren't checked at all.
 *   <li>A browser asking {@code /me} without a login has its own count. The web app asks each time
 *       it loads, and visitors who only look around shouldn't use up their address's login
 *       attempts.
 *   <li>Everyone else is counted: login attempts, and calls without a login.
 * </ul>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
@RequiredArgsConstructor
class LimitByAddress extends OncePerRequestFilter {

    /** Asked for by Docker, every few seconds. */
    private static final RequestMatcher HEALTH = path("/actuator/health/**");

    private static final RequestMatcher WEBHOOKS = path("/webhooks/**");
    private static final RequestMatcher ME = path("/api/v1/me");

    private static final int IPV6_NETWORK_BYTES = 8;

    private final HttpSessionSecurityContextRepository sessions =
            new HttpSessionSecurityContextRepository();

    private final RequestCounts counts;
    private final HandlerExceptionResolver handlerExceptionResolver;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return HEALTH.matches(request);
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // The connection's own address, never a header's: anyone can write an X-Forwarded-For.
        String address = countedAs(request.getRemoteAddr());
        if (WEBHOOKS.matches(request)) {
            goOnUnless(counts.count(Limit.STRIPE_WEBHOOKS, address), request, response, chain);
        } else if (request.getHeader(HttpHeaders.AUTHORIZATION) != null) {
            goOnUnless(counts.waitFor(Limit.WITHOUT_LOGIN, address), request, response, chain);
            if (response.getStatus() == HttpStatus.UNAUTHORIZED.value()) {
                counts.count(Limit.WITHOUT_LOGIN, address);
            }
        } else if (sessions.containsContext(request)) {
            chain.doFilter(request, response);
        } else {
            Limit limit = ME.matches(request) ? Limit.LOGGED_OUT_ME : Limit.WITHOUT_LOGIN;
            goOnUnless(counts.count(limit, address), request, response, chain);
        }
    }

    private void goOnUnless(
            Duration wait,
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain chain)
            throws ServletException, IOException {
        if (wait.isPositive()) {
            handlerExceptionResolver.resolveException(
                    request, response, null, new TooManyRequestsException(wait));
        } else {
            chain.doFilter(request, response);
        }
    }

    /**
     * What an address is counted as. An IPv6 address counts as its first 64 bits: one home or
     * server usually gets all the addresses behind them, and could otherwise use a new one for
     * every request.
     */
    static String countedAs(String address) {
        try {
            // Always digits, never a name, so nothing is looked up.
            InetAddress parsed = InetAddress.getByName(address);
            return parsed instanceof Inet6Address
                    ? HexFormat.of()
                            .formatHex(Arrays.copyOf(parsed.getAddress(), IPV6_NETWORK_BYTES))
                    : parsed.getHostAddress();
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("Not a network address", e);
        }
    }

    private static RequestMatcher path(String pattern) {
        return PathPatternRequestMatcher.withDefaults().matcher(pattern);
    }
}
