package io.github.technoflask.flowpay.platform;

import io.github.technoflask.flowpay.platform.authz.StaffRole;
import java.util.List;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.access.BearerTokenAccessDeniedHandler;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Which paths need a login, which need a staff role, and how a refusal is answered. The same
 * however the caller proved who they are, so every filter chain applies this one bean: the
 * platform's own for bearer tokens, and the gateway's for browser sessions.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class AccessRules {

    private final HandlerExceptionResolver exceptionResolver;
    private final List<StaffPath> staffPaths;

    public void applyTo(HttpSecurity http) throws Exception {
        http.authorizeHttpRequests(
                        requests -> {
                            requests.requestMatchers(
                                            "/actuator/health", "/actuator/health/**", "/error")
                                    .permitAll();
                            // ADR-0010's outer layer: one rule per staff role gates every endpoint
                            // under its prefix before a controller runs, in every service, so a
                            // staff use case that forgot its policy check is still guarded.
                            staffPaths.forEach(
                                    path ->
                                            requests.requestMatchers(path.matcher())
                                                    .hasRole(path.role().role()));
                            requests.anyRequest().authenticated();
                        })
                .exceptionHandling(
                        exceptions ->
                                exceptions
                                        .authenticationEntryPoint(unauthenticated())
                                        .accessDeniedHandler(accessDenied()));
    }

    /**
     * 401. The bearer handler sets the status and the RFC 6750 WWW-Authenticate header but writes
     * no body. The MVC exception resolver then writes it through PlatformExceptionHandler, so 401
     * and 403 look like every other problem response.
     */
    AuthenticationEntryPoint unauthenticated() {
        AuthenticationEntryPoint bearer = new BearerTokenAuthenticationEntryPoint();
        return (request, response, exception) -> {
            bearer.commence(request, response, exception);
            exceptionResolver.resolveException(request, response, null, exception);
        };
    }

    /**
     * 403. On a staff path it is audited and answered with the service's code for that role, like
     * the policy's own. A missing CSRF token says nothing about the caller's role, so it isn't.
     */
    AccessDeniedHandler accessDenied() {
        AccessDeniedHandler bearer = new BearerTokenAccessDeniedHandler();
        return (request, response, exception) -> {
            bearer.handle(request, response, exception);
            Exception answered =
                    staffPaths.stream()
                            .filter(path -> !(exception instanceof CsrfException))
                            .filter(path -> path.matcher().matches(request))
                            .findFirst()
                            .<Exception>map(
                                    path ->
                                            Authorizer.denyStaffPath(
                                                    path.role(), path.deniedCode()))
                            .orElse(exception);
            exceptionResolver.resolveException(request, response, null, answered);
        };
    }

    /** One staff role's edge rule: its prefix, and the code this service refuses it with. */
    record StaffPath(StaffRole role, RequestMatcher matcher, String deniedCode) {}
}
