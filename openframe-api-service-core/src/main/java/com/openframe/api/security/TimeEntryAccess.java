package com.openframe.api.security;

import com.openframe.api.service.TimeEntryService;
import com.openframe.data.document.timetracking.TimeEntry;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.authentication.AuthPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

import java.util.Objects;

import static com.openframe.graphql.relay.NodeType.TIME_ENTRY;
import static com.openframe.graphql.relay.NodeType.USER;

/**
 * Who may change a time entry besides an Admin: its author, and anyone logging time for themselves. Called from
 * {@code @PreAuthorize} on the time entry mutations ({@code @timeEntryAccess.isAuthor(#id, authentication)}), so
 * the service holds no access decision. Ids are the Relay ids the mutations receive.
 */
@Component("timeEntryAccess")
@RequiredArgsConstructor
public class TimeEntryAccess {

    private final TimeEntryService timeEntryService;
    private final RelayIdCodec relayIdCodec;

    /**
     * Whether the caller wrote the time entry. False for an entry that does not exist, so a caller who is not an
     * Admin learns nothing about other people's entries.
     *
     * @param entryId        the entry's Relay id
     * @param authentication the caller
     */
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

    /**
     * Whether {@code userId} is the caller: logging or moving time to oneself.
     *
     * @param userId         a user's Relay id
     * @param authentication the caller
     */
    public boolean isSelf(String userId, Authentication authentication) {
        String callerId = callerId(authentication);
        if (callerId == null || userId == null) {
            return false;
        }
        return Objects.equals(callerId, relayIdCodec.decode(userId, USER));
    }

    /** The signed-in person's user id, or null for a caller that is not a person's token. */
    private static String callerId(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof Jwt jwt)) {
            return null;
        }
        return AuthPrincipal.fromJwt(jwt).getId();
    }
}
