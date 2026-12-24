package io.github.technoflask.flowpay.gateway.login;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.web.authentication.logout.LogoutHandler;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Ends Keycloak's session too, so the refresh token is worth nothing afterwards.
 *
 * <p>The gateway asks Keycloak itself. Spring's ready-made way sends the browser to Keycloak with
 * the ID token in the URL, and no token should reach the browser. If Keycloak doesn't answer, the
 * logout still goes ahead here, and Keycloak's session ends by itself once unused.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class KeycloakLogout implements LogoutHandler {

    private final KeycloakRealm realm;
    private final OAuth2AuthorizedClientRepository tokens;
    private final RestClient keycloak = KeycloakLogin.keycloakClient();

    @Override
    public void logout(
            HttpServletRequest request,
            HttpServletResponse response,
            @Nullable Authentication user) {
        if (user == null) {
            return;
        }
        OAuth2AuthorizedClient login =
                tokens.loadAuthorizedClient(KeycloakLogin.REGISTRATION, user, request);
        if (login == null || login.getRefreshToken() == null) {
            return;
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", KeycloakLogin.CLIENT_ID);
        form.add("client_secret", realm.clientSecret());
        form.add("refresh_token", login.getRefreshToken().getTokenValue());
        try {
            keycloak.post()
                    .uri(realm.logoutEndpoint())
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientException | OAuth2AuthorizationException e) {
            log.warn("Logged out here, but Keycloak didn't end its session: {}", e.getMessage());
        }
    }
}
