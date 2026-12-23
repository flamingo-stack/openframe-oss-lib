package com.openframe.authz.security.grant;

import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;

import java.util.List;
import java.util.Optional;

@RequiredArgsConstructor
public class PrincipalGrants {

    private static final String BEGAN_WITH_ANOTHER_GRANT =
            "The session began with another grant and cannot be renewed with this one.";

    private final List<PrincipalGrant> grants;

    public boolean customizeIfOwned(JwtEncodingContext context, String tenantId) {
        AuthorizationGrantType asked = context.getAuthorizationGrantType();
        Optional<PrincipalGrant> owner = ownerOf(asked);
        if (owner.isPresent()) {
            owner.get().customize(context, tenantId);
            return true;
        }
        OAuth2Authorization session = context.getAuthorization();
        if (startedWithOne(session)) {
            OAuth2Error refusal = new OAuth2Error(OAuth2ErrorCodes.INVALID_GRANT, BEGAN_WITH_ANOTHER_GRANT, null);
            throw new OAuth2AuthenticationException(refusal);
        }
        return false;
    }

    public boolean isEmpty() {
        return grants.isEmpty();
    }

    public boolean startedWithOne(OAuth2Authorization authorization) {
        if (authorization == null) {
            return false;
        }
        AuthorizationGrantType begunWith = authorization.getAuthorizationGrantType();
        return ownerOf(begunWith).isPresent();
    }

    private Optional<PrincipalGrant> ownerOf(AuthorizationGrantType grantType) {
        if (grantType == null) {
            return Optional.empty();
        }
        return grants.stream()
                .filter(grant -> grant.owns(grantType))
                .findFirst();
    }
}
