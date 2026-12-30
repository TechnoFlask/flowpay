package io.github.technoflask.flowpay.gateway.login;

import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.stereotype.Component;

/**
 * Chooses the form Keycloak opens with: login, or sign-up for {@code
 * /oauth2/authorization/keycloak?sign-up}.
 *
 * <p>A login always asks for the password. Otherwise Keycloak's own cookie would let a user back in
 * without one after their session here expired, and the short idle limit would mean nothing.
 */
@Component
class LoginOrSignUp implements OAuth2AuthorizationRequestResolver {

    private final OAuth2AuthorizationRequestResolver springs;

    LoginOrSignUp(ClientRegistrationRepository clientRegistrations) {
        springs = new DefaultOAuth2AuthorizationRequestResolver(clientRegistrations);
    }

    @Override
    public @Nullable OAuth2AuthorizationRequest resolve(HttpServletRequest request) {
        return withForm(springs.resolve(request), request);
    }

    @Override
    public @Nullable OAuth2AuthorizationRequest resolve(
            HttpServletRequest request, String clientRegistrationId) {
        return withForm(springs.resolve(request, clientRegistrationId), request);
    }

    private static @Nullable OAuth2AuthorizationRequest withForm(
            @Nullable OAuth2AuthorizationRequest toKeycloak, HttpServletRequest request) {
        if (toKeycloak == null) {
            return null;
        }
        String form = request.getParameter("sign-up") == null ? "login" : "create";
        return OAuth2AuthorizationRequest.from(toKeycloak)
                .additionalParameters(parameters -> parameters.put("prompt", form))
                .build();
    }
}
