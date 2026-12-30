package com.openframe.authz.service.user;

import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.access.LegacyRoleProjection;
import com.openframe.data.document.user.Invitation;
import com.openframe.data.document.user.UserRole;

import java.util.ArrayList;
import java.util.List;

/**
 * What a person joining the tenant is given: the legacy {@code roles} and, from RBAC, a role and customers. With
 * an assignment the roles are what the role stands for (design doc #55, section 3); without one the roles alone
 * decide, as today.
 *
 * @param roles  the legacy roles stored on the person
 * @param access the role and customers; null keeps today's meaning of the roles
 */
public record MemberAccess(List<UserRole> roles, AccessAssignment access) {

    /** Today's roles alone. */
    public static MemberAccess legacy(List<UserRole> roles) {
        return new MemberAccess(roles == null ? new ArrayList<>() : new ArrayList<>(roles), null);
    }

    /** A role and customers, with the legacy roles they stand for. */
    public static MemberAccess of(AccessAssignment access) {
        return new MemberAccess(LegacyRoleProjection.rolesFor(access.getRoleId()), access);
    }

    /** What an invitation gives: its assignment when it has one, otherwise its roles. */
    public static MemberAccess of(Invitation invitation) {
        return invitation.getAccess() == null ? legacy(invitation.getRoles()) : of(invitation.getAccess());
    }
}
