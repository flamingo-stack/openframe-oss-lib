package com.openframe.authz.util;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

import java.util.Optional;

/**
 * Reads what the sign-in callbacks pull off the authenticated principal: the {@link OidcUser}, the
 * provider registration id, and the email, which for a password sign-in is the user name. One place
 * so the {@code instanceof OAuth2AuthenticationToken} dance isn't re-typed at every call site.
 */
public final class SsoAuthentication {

    private SsoAuthentication() {
    }

    public static Optional<OidcUser> oidcUser(Authentication authentication) {
        return authentication instanceof OAuth2AuthenticationToken token
                && token.getPrincipal() instanceof OidcUser user
                ? Optional.of(user) : Optional.empty();
    }

    public static String email(Authentication authentication) {
        Object principal = authentication.getPrincipal();
        if (principal instanceof OidcUser oidcUser) {
            return OidcUserUtils.resolveEmail(oidcUser);
        }
        return principal instanceof UserDetails userDetails ? userDetails.getUsername() : authentication.getName();
    }

    /** The provider the principal authenticated with ({@code google}/{@code microsoft}/{@code apple}), or {@code null}. */
    public static String registrationId(Authentication authentication) {
        return authentication instanceof OAuth2AuthenticationToken token
                ? token.getAuthorizedClientRegistrationId() : null;
    }
}
