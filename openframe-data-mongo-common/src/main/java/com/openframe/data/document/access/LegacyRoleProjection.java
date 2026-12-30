package com.openframe.data.document.access;

import com.openframe.data.document.user.UserRole;
import lombok.experimental.UtilityClass;

import java.util.ArrayList;
import java.util.List;

/**
 * The legacy {@code users.roles} a role id stands for, so every reader still on {@code roles} (the gateway,
 * services in {@code openframe.access.mode=off}, older libs) never sees more than the role (design doc #55,
 * section 3): {@code ADMIN} for Admin, {@code OWNER} for the Owner (an Owner is an Admin too, see
 * {@link UserRole#effective}), nothing below Admin.
 */
@UtilityClass
public class LegacyRoleProjection {

    /** The Owner's role id. */
    public static final String OWNER = "OWNER";

    /** The Admin's role id. */
    public static final String ADMIN = "ADMIN";

    /** A new, mutable list: what {@code users.roles} holds for {@code roleId}. */
    public static List<UserRole> rolesFor(String roleId) {
        List<UserRole> roles = new ArrayList<>();
        if (OWNER.equals(roleId)) {
            roles.add(UserRole.OWNER);
        } else if (ADMIN.equals(roleId)) {
            roles.add(UserRole.ADMIN);
        }
        return roles;
    }
}
