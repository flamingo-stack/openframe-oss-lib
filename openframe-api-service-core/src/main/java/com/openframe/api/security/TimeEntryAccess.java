package com.openframe.api.security;

import com.openframe.api.service.TimeEntryService;
import com.openframe.data.document.timetracking.TimeEntry;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.access.AccessCheck;
import com.openframe.security.access.LegacyRoles;
import com.openframe.security.access.Permissions;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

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

    /** Whether the caller may log time for {@code userId} (a Relay id): the Owner or an Admin, or Manage for oneself. */
    public boolean canCreate(String userId, Authentication authentication) {
        return changesEveryonesEntries(authentication) || (managesOwn(authentication) && isSelf(userId, authentication));
    }

    /**
     * Whether the caller may change the entry {@code entryId} and, when {@code newUserId} is set, move it to that
     * person: the Owner or an Admin, or with Manage their own entry kept their own.
     */
    public boolean canChange(String entryId, String newUserId, Authentication authentication) {
        if (changesEveryonesEntries(authentication)) {
            return true;
        }
        boolean keptOwn = newUserId == null || isSelf(newUserId, authentication);
        return managesOwn(authentication) && isAuthor(entryId, authentication) && keptOwn;
    }

    /** Whether the caller may unlink or delete the entry {@code entryId}: the Owner or an Admin, or Manage on their own. */
    public boolean canChange(String entryId, Authentication authentication) {
        return canChange(entryId, null, authentication);
    }

    /** Whether the caller wrote the entry (a Relay id); false for an unknown entry or an id of another type. */
    public boolean isAuthor(String entryId, Authentication authentication) {
        String callerId = CallerIds.personId(authentication);
        if (callerId == null) {
            return false;
        }
        return OwnIds.rawIdOf(relayIdCodec, entryId, TIME_ENTRY)
                .flatMap(timeEntryService::getTimeEntry)
                .map(TimeEntry::getUserId)
                .filter(callerId::equals)
                .isPresent();
    }

    /** Whether {@code userId} (a Relay id) is the caller; false for a device, no id or an id of another type. */
    public boolean isSelf(String userId, Authentication authentication) {
        String callerId = CallerIds.personId(authentication);
        if (callerId == null) {
            return false;
        }
        return OwnIds.rawIdOf(relayIdCodec, userId, USER)
                .filter(callerId::equals)
                .isPresent();
    }

    /** Time entries Manage: adding and editing one's own entries. */
    private boolean managesOwn(Authentication authentication) {
        return accessCheck.has(authentication, Permissions.TIME_ENTRIES_MANAGE);
    }
}
