package io.github.technoflask.flowpay.gateway.login;

import io.github.technoflask.flowpay.platform.Problems;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.ClientAuthorizationRequiredException;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Answers a request whose access token had expired and couldn't be refreshed. Nothing was forwarded
 * yet, so nothing happened. Either Keycloak refused, because the login is over (the user was
 * disabled, say, or logged out from Keycloak's side), and the session ends with it: 401, log in
 * again. Or Keycloak didn't answer, which says nothing about the login: 503, and the session stays.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
@Slf4j
class EndedLoginHandler {

    private static final String RETRY_AFTER_SECONDS = "5";

    private final SecurityContextLogoutHandler sessionEnd = new SecurityContextLogoutHandler();

    @ExceptionHandler(OAuth2AuthorizationException.class)
    ResponseEntity<ProblemDetail> notRefreshed(
            OAuth2AuthorizationException ex,
            HttpServletRequest request,
            HttpServletResponse response) {
        if (loginIsOver(ex)) {
            sessionEnd.logout(
                    request, response, SecurityContextHolder.getContext().getAuthentication());
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(
                            Problems.of(
                                    HttpStatus.UNAUTHORIZED,
                                    "UNAUTHENTICATED",
                                    "Your login has ended. Log in again."));
        }
        log.warn("Keycloak didn't refresh a token: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS)
                .body(
                        Problems.of(
                                HttpStatus.SERVICE_UNAVAILABLE,
                                "TEMPORARILY_UNAVAILABLE",
                                "The request was not carried out. Try again shortly."));
    }

    /** The second case: a request that ran beside the one that ended the login. */
    private static boolean loginIsOver(OAuth2AuthorizationException ex) {
        return OAuth2ErrorCodes.INVALID_GRANT.equals(ex.getError().getErrorCode())
                || ex instanceof ClientAuthorizationRequiredException;
    }
}
