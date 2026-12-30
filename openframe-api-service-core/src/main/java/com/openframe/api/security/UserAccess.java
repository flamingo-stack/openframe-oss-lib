package com.openframe.api.security;

import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.access.AccessCheck;
import com.openframe.security.access.Permissions;
import com.openframe.api.service.access.UserAccessService;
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
    private final UserAccessService userAccessService;

    /**
     * Whether the caller may edit the user {@code userId} (a Relay id or a raw id): themselves, or anyone of this
     * tenant for a person with Users and roles Manage. The user is looked up by tenant, as the other people operations
     * do, so an id of another tenant answers "not found" instead of being changed (a plain by-id read is not
     * tenant-filtered).
     *
     * @throws com.openframe.api.exception.UserNotFoundException when the id is no person of this tenant
     */
    public boolean canChange(String userId, Authentication authentication) {
        if (isSelf(userId, authentication)) {
            return true;
        }
        if (!accessCheck.has(authentication, Permissions.USERS_AND_ROLES_MANAGE)) {
            return false;
        }
        userAccessService.requirePerson(relayIdCodec.decode(userId, USER));
        return true;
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
