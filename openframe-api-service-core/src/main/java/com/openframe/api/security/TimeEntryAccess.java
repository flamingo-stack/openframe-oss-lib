package com.openframe.api.security;

import com.openframe.api.service.TimeEntryService;
import com.openframe.data.document.timetracking.TimeEntry;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

import java.util.Objects;

import static com.openframe.graphql.relay.NodeType.TIME_ENTRY;
import static com.openframe.graphql.relay.NodeType.USER;

/** Who besides an Admin may change a time entry: its author, or a person logging time for themselves. */
@Component("timeEntryAccess")
@RequiredArgsConstructor
public class TimeEntryAccess {

    private final TimeEntryService timeEntryService;
    private final RelayIdCodec relayIdCodec;

    /** Whether the caller wrote the entry (a Relay id); false for an unknown entry. */
    public boolean isAuthor(String entryId, Authentication authentication) {
        String callerId = callerId(authentication);
        if (callerId == null || entryId == null) {
            return false;
        }
        String rawId = relayIdCodec.decode(entryId, TIME_ENTRY);
        return timeEntryService.getTimeEntry(rawId)
                .map(TimeEntry::getUserId)
                .filter(callerId::equals)
                .isPresent();
    }

    /** Whether {@code userId} (a Relay id) is the caller. */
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
