package com.openframe.api.security;

import com.openframe.api.service.TimeEntryService;
import com.openframe.data.document.timetracking.TimeEntry;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.access.AccessCheck;
import com.openframe.security.access.LegacyRoles;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.util.Objects;

import static com.openframe.graphql.relay.NodeType.TIME_ENTRY;
import static com.openframe.graphql.relay.NodeType.USER;

/**
 * Whose time entries a caller may change: with Time entries Manage, their own (the author, or a person logging
 * time for themselves); other people's stay with the Owner and Admins (the role editor's catalogue).
 */
@Component("timeEntryAccess")
@RequiredArgsConstructor
public class TimeEntryAccess {

    private final TimeEntryService timeEntryService;
    private final RelayIdCodec relayIdCodec;
    private final AccessCheck accessCheck;

    /**
     * Whether the caller changes anyone's entries: the Owner or an Admin. The catalogue has no level for other
     * people's time, so this reads the {@code ADMIN} authority, which with the mode on comes only from the resolved
     * Owner or Admin role ({@code LegacyRoles}), never from the token.
     */
    public boolean changesEveryonesEntries(Authentication authentication) {
        return accessCheck.has(authentication, LegacyRoles.ADMIN);
    }

    /** Whether the caller wrote the entry (a Relay id); false for an unknown entry. */
    public boolean isAuthor(String entryId, Authentication authentication) {
        String callerId = CallerIds.personId(authentication);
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
        String callerId = CallerIds.personId(authentication);
        if (callerId == null || userId == null) {
            return false;
        }
        return Objects.equals(callerId, relayIdCodec.decode(userId, USER));
    }
}
