package com.openframe.api.security;

import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import lombok.experimental.UtilityClass;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;

/** The person behind a request, for the authorization beans that compare an object's owner with the caller. */
@UtilityClass
class CallerIds {

    /** The person's user id; null for a device token or a caller without a token. */
    static String personId(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof Jwt jwt)) {
            return null;
        }
        AuthPrincipal principal = AuthPrincipal.fromJwt(jwt);
        return principal.getActorType() == ActorType.AGENT ? null : principal.getId();
    }
}
