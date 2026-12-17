package com.openframe.api.security;

import com.openframe.graphql.relay.RelayIdCodec;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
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
        String callerId = CallerIds.personId(authentication);
        if (callerId == null || userId == null) {
            return false;
        }
        return Objects.equals(callerId, relayIdCodec.decode(userId, USER));
    }
}
