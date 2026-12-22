package com.openframe.api.dto.access;

/**
 * Who holds a role: active people, open invitations and API keys. A custom role is deleted only when all three
 * are zero.
 *
 * @param users       active people with the role
 * @param invitations pending invitations that give it
 * @param apiKeys     API keys with it, enabled or not
 */
public record RoleHolders(long users, long invitations, long apiKeys) {

    /** Whether nobody holds the role. */
    public boolean isEmpty() {
        return users == 0 && invitations == 0 && apiKeys == 0;
    }
}
