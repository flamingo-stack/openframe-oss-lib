package com.openframe.security.access;

import org.springframework.util.StringUtils;

import java.io.Serial;
import java.io.Serializable;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * What one request may do and where, resolved per request from the person's (or key's) role and customers.
 * Services never build it; Spring Security puts it on {@link AccessAuthentication} before any code runs.
 *
 * <p>The constructor refuses a combination that cannot happen, so a resolver bug fails loudly instead of
 * granting more: a device, Fae or system job holds no role; a person, Mingo or a key holds one; Owner and
 * Admin always have every area at Manage and every customer; only a person (or Mingo for them) is the Owner.
 *
 * <p>For API keys this follows the brief (design doc #55, 5.5): a key is never Owner (a key migrated from the
 * Owner gets Admin) and an Admin key always sees every customer; the resolver refuses a stored key that breaks
 * either as a failed authentication, not an exception.
 *
 * @param type   who the request runs as
 * @param roleId the role's id: a {@link BuiltInRole#getId()} or a custom role's document id; null exactly
 *               for a type without a role (device, Fae, system)
 * @param levels the role's levels; none for a type without a role
 * @param scope  the customers the request may touch
 */
public record Access(PrincipalType type, String roleId, AccessLevels levels, CustomerScope scope)
        implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** The types that act without a role: their checks are the type authority alone. */
    private static final Set<PrincipalType> ROLELESS = EnumSet.of(
            PrincipalType.DEVICE, PrincipalType.FAE, PrincipalType.SYSTEM);

    /** The types that may hold the Owner role: a person, and Mingo acting for them. Never a key. */
    private static final Set<PrincipalType> MAY_BE_OWNER = EnumSet.of(PrincipalType.STAFF, PrincipalType.MINGO);

    public Access {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(levels, "levels");
        Objects.requireNonNull(scope, "scope");
        if (ROLELESS.contains(type)) {
            if (holdsRoleOrLevels(roleId, levels)) {
                throw new IllegalArgumentException(type + " holds no role or levels");
            }
        } else if (!StringUtils.hasText(roleId)) {
            throw new IllegalArgumentException(type + " needs a role");
        }
        BuiltInRole.byId(roleId).filter(BuiltInRole::isLocked).ifPresent(role -> requireLocked(role, type, levels, scope));
    }

    /** Whether a role id or any level is set: never for a device, Fae or system job. */
    private static boolean holdsRoleOrLevels(String roleId, AccessLevels levels) {
        return roleId != null || !levels.equals(AccessLevels.none());
    }

    /** Owner and Admin: every area at Manage, every customer, and the Owner only for a person or Mingo. */
    private static void requireLocked(BuiltInRole role, PrincipalType type, AccessLevels levels, CustomerScope scope) {
        if (!levels.equals(role.getTemplateLevels()) || !scope.all()) {
            throw new IllegalArgumentException(role.getId() + " has every area at Manage and every customer");
        }
        if (role == BuiltInRole.OWNER && !MAY_BE_OWNER.contains(type)) {
            throw new IllegalArgumentException(type + " cannot hold the Owner role");
        }
    }

    /** A person holding a built-in role, all customers. */
    public static Access staff(BuiltInRole role) {
        return new Access(PrincipalType.STAFF, role.getId(), role.getTemplateLevels(), CustomerScope.allCustomers());
    }

    /**
     * A principal without a role, within {@code scope}: a device or Fae sees its own customer, a system job
     * every customer.
     *
     * @throws IllegalArgumentException for a type that holds a role
     */
    public static Access withoutRole(PrincipalType type, CustomerScope scope) {
        return new Access(type, null, AccessLevels.none(), scope);
    }

    /** A background job that acts for nobody, across every customer. */
    public static Access system() {
        return withoutRole(PrincipalType.SYSTEM, CustomerScope.allCustomers());
    }

    /**
     * Whether the role is the built-in Owner. Package-private on purpose: services never branch on a role name
     * (design doc #55, decision 15); they check a permission such as {@link Permissions#OWNERSHIP_TRANSFER}.
     */
    boolean isOwner() {
        return BuiltInRole.OWNER.getId().equals(roleId);
    }

    /** Owner or Admin. Package-private for the same reason as {@link #isOwner()}. */
    boolean isAdmin() {
        return isOwner() || BuiltInRole.ADMIN.getId().equals(roleId);
    }

    /** Whether the role sets {@code area} at {@code level} or above. */
    public boolean has(Area area, Level level) {
        return levels.has(area, level);
    }

    /**
     * The authorities this access grants: the type ({@code STAFF}, plus {@code MINGO} for Mingo), one
     * permission per area the role sets, and {@link Permissions#OWNERSHIP_TRANSFER} for the Owner in person:
     * Mingo acting for the Owner never transfers ownership. Manage does not list View; the role hierarchy adds it
     * where authorities are checked.
     */
    public Set<String> authorities() {
        Set<String> authorities = new LinkedHashSet<>();
        authorities.add(type.authority());
        if (type == PrincipalType.MINGO) {
            authorities.add(PrincipalType.STAFF.authority());
        }
        authorities.addAll(levels.permissions());
        if (isOwner() && type == PrincipalType.STAFF) {
            authorities.add(Permissions.OWNERSHIP_TRANSFER);
        }
        return authorities;
    }
}
