package io.github.technoflask.flowpay.gateway.login;

import io.github.technoflask.flowpay.platform.AccessRules;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.RequestCacheConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.logout.CompositeLogoutHandler;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;
import org.springframework.security.web.authentication.logout.LogoutHandler;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.security.web.csrf.CsrfFilter;

/**
 * The filter chain for browsers: any request without an {@code Authorization} header. A caller with
 * one, such as Bruno, brings a token and gets the platform's chain, with no session and no CSRF
 * check: no browser adds that header by itself.
 *
 * <ul>
 *   <li>{@code GET /oauth2/authorization/keycloak} starts a login.
 *   <li>{@code GET /login/oauth2/code/keycloak} is where Keycloak sends the browser back.
 *   <li>{@code POST /logout} ends the session here and in Keycloak.
 *   <li>{@code GET /api/v1/me} says who is logged in ({@link MeController}).
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class BrowserSecurity {

    /** The Angular app, which is served from the gateway's own address. */
    private static final String APP = "/";

    private static final String APP_AFTER_FAILED_LOGIN = "/?login=failed";

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 1)
    SecurityFilterChain browserFilterChain(
            HttpSecurity http,
            AccessRules accessRules,
            KeycloakLogout keycloakLogout,
            @Value("${server.servlet.session.cookie.name}") String sessionCookie,
            @Value("${flowpay.gateway.longest-login}") Duration longestLogin,
            @Value("${server.servlet.session.timeout}") Duration longestIdle)
            throws Exception {
        LogoutHandler endOfLogin =
                new CompositeLogoutHandler(keycloakLogout, new SecurityContextLogoutHandler());
        // Includes the 401 for a request without a session. Spring's own answer would be a redirect
        // to the login page, which is no use to a call made by JavaScript.
        accessRules.applyTo(http);
        return http.securityMatcher(request -> request.getHeader(HttpHeaders.AUTHORIZATION) == null)
                .oauth2Login(
                        login ->
                                login.loginPage(APP)
                                        .defaultSuccessUrl(APP, true)
                                        .failureUrl(APP_AFTER_FAILED_LOGIN))
                .logout(
                        logout ->
                                logout.addLogoutHandler(keycloakLogout)
                                        .deleteCookies(sessionCookie)
                                        .logoutSuccessHandler(
                                                new HttpStatusReturningLogoutSuccessHandler(
                                                        HttpStatus.NO_CONTENT)))
                // The token goes out in a cookie that JavaScript can read, and must come back in
                // the X-XSRF-TOKEN header. Angular's HTTP client does that by itself.
                .csrf(
                        csrf ->
                                csrf.spa()
                                        .requireCsrfProtectionMatcher(
                                                BrowserSecurity::isWriteInASession))
                // Both right after the session is read, so nothing further on sees a login that is
                // over.
                .addFilterAfter(
                        new LongestLogin(longestLogin, endOfLogin),
                        SecurityContextHolderFilter.class)
                .addFilterAfter(
                        new IdleLogin(longestIdle, Clock.systemUTC(), endOfLogin),
                        LongestLogin.class)
                // Would open a session for every refused request, to return to after a login.
                .requestCache(RequestCacheConfigurer::disable)
                .build();
    }

    /** Without a session there is nothing to forge: the request gets its 401 instead of a 403. */
    private static boolean isWriteInASession(HttpServletRequest request) {
        return CsrfFilter.DEFAULT_CSRF_MATCHER.matches(request)
                && request.getSession(false) != null;
    }
}
