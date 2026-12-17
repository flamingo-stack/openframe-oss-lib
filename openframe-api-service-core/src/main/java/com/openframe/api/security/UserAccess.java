package com.openframe.api.security;

import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.access.AccessCheck;
import com.openframe.security.access.Permissions;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import static com.openframe.graphql.relay.NodeType.USER;

/** Who may change a user: a person with Users and roles Manage, or the user themselves (own profile). */
@Component("userAccess")
@RequiredArgsConstructor
public class UserAccess {

    private final RelayIdCodec relayIdCodec;
    private final AccessCheck accessCheck;

    /** Whether the caller may edit or delete the user {@code userId} (a Relay id or a raw id). */
    public boolean canChange(String userId, Authentication authentication) {
        return accessCheck.has(authentication, Permissions.USERS_AND_ROLES_MANAGE) || isSelf(userId, authentication);
    }

    /**
     * Whether {@code userId} (a Relay id or a raw id) is the caller; false for a device, a missing id or a Relay id
     * of another type.
     */
    public boolean isSelf(String userId, Authentication authentication) {
        String callerId = CallerIds.personId(authentication);
        if (callerId == null) {
            return false;
        }
        return OwnIds.rawIdOf(relayIdCodec, userId, USER)
                .filter(callerId::equals)
                .isPresent();
    }
}
