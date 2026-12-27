package io.github.technoflask.flowpay.gateway.login;

import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.stereotype.Component;

/**
 * Who a session belongs to, and their roles. Keycloak puts the roles in the access token, not the
 * ID token, so it is verified and read exactly as one in an {@code Authorization} header is. Runs
 * at login and again after each refresh, so a session never keeps a role the token has lost.
 */
@Component
@RequiredArgsConstructor
class UserFromAccessToken implements OAuth2UserService<OidcUserRequest, OidcUser> {

    private final JwtDecoder accessTokens;
    private final JwtAuthenticationConverter roles;

    @Override
    public OidcUser loadUser(OidcUserRequest login) {
        Jwt accessToken = verified(login.getAccessToken().getTokenValue());
        Authentication caller = Objects.requireNonNull(roles.convert(accessToken));
        return new DefaultOidcUser(caller.getAuthorities(), login.getIdToken());
    }

    private Jwt verified(String accessToken) {
        try {
            return accessTokens.decode(accessToken);
        } catch (JwtException e) {
            throw new OAuth2AuthenticationException(
                    new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN), e);
        }
    }
}
