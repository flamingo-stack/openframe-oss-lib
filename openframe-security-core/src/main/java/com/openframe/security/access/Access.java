package com.openframe.security.access;

import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * What one request may do and where, resolved per request from the person's (or key's) role and customers.
 * Services never build it; Spring Security puts it on {@link AccessAuthentication} before any code runs.
 *
 * @param type   who the request runs as
 * @param roleId the role's id: a {@link BuiltInRole#id()} or a custom role's document id; null for a type
 *               without a role (device, Fae, system)
 * @param levels the role's levels
 * @param scope  the customers the request may touch
 */
public record Access(PrincipalType type, String roleId, AccessLevels levels, CustomerScope scope) {

    public Access {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(levels, "levels");
        Objects.requireNonNull(scope, "scope");
    }

    /** A staff member holding a built-in role, all customers. */
    public static Access staff(BuiltInRole role) {
        return new Access(PrincipalType.STAFF, role.id(), role.templateLevels(), CustomerScope.allCustomers());
    }

    /** A principal with no role: a device, Fae or a system job. Its checks are the type authority alone. */
    public static Access withoutRole(PrincipalType type) {
        return new Access(type, null, AccessLevels.none(), CustomerScope.allCustomers());
    }

    public boolean isOwner() {
        return BuiltInRole.OWNER.id().equals(roleId);
    }

    /** Owner or Admin: every area at Manage and every customer, whatever is stored. */
    public boolean isAdmin() {
        return isOwner() || BuiltInRole.ADMIN.id().equals(roleId);
    }

    public boolean has(Area area, Level level) {
        return levels.has(area, level);
    }

    /**
     * The authorities this access grants: the type ({@code STAFF}, plus {@code MINGO} for Mingo), one
     * permission per area the role sets, and {@link Permissions#OWNER} for the Owner. Manage does not list
     * View; the role hierarchy adds it where authorities are checked.
     */
    public Set<String> authorities() {
        Set<String> authorities = new LinkedHashSet<>();
        authorities.add(type.authority());
        if (type == PrincipalType.MINGO) {
            authorities.add(PrincipalType.STAFF.authority());
        }
        authorities.addAll(levels.permissions());
        if (isOwner()) {
            authorities.add(Permissions.OWNER);
        }
        return authorities;
    }
}
