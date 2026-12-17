package com.openframe.api.security;

import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

import java.util.Objects;

import static com.openframe.graphql.relay.NodeType.USER;

/** Who besides a person with Users and roles Manage may change a user: the user themselves (own profile). */
@Component("userAccess")
@RequiredArgsConstructor
public class UserAccess {

    private final RelayIdCodec relayIdCodec;

    /** Whether {@code userId} (a Relay id or a raw id) is the caller; false for a device or a missing id. */
    public boolean isSelf(String userId, Authentication authentication) {
        String callerId = callerId(authentication);
        if (callerId == null || userId == null) {
            return false;
        }
        return Objects.equals(callerId, relayIdCodec.decode(userId, USER));
    }

    /** The person's user id; null for a device token or a caller without a token. */
    private static String callerId(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof Jwt jwt)) {
            return null;
        }
        AuthPrincipal principal = AuthPrincipal.fromJwt(jwt);
        return principal.getActorType() == ActorType.AGENT ? null : principal.getId();
    }
}
