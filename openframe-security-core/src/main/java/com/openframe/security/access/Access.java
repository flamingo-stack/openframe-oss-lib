package com.openframe.security.access;

import org.springframework.util.StringUtils;

import java.io.Serial;
import java.io.Serializable;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * What one request may do and where. Either {@link WithRole} (a person, Mingo or an API key) or {@link Roleless}
 * (a device, Fae or a system job), so a roleless principal can never carry a role.
 */
public sealed interface Access extends Serializable permits Access.WithRole, Access.Roleless {

    /** Who the request runs as. */
    PrincipalType type();

    /** The role's levels; none without a role. */
    AccessLevels levels();

    /** The customers the request may touch. */
    CustomerScope scope();

    /** The authorities this access grants; Manage does not list View, the role hierarchy adds it. */
    Set<String> authorities();

    /** Whether the role sets {@code area} at {@code level} or above. */
    default boolean has(Area area, Level level) {
        return levels().has(area, level);
    }

    /** A person holding a built-in role, all customers. */
    static WithRole staff(BuiltInRole role) {
        return new WithRole(PrincipalType.STAFF, role.getId(), role.getTemplateLevels(), CustomerScope.allCustomers());
    }

    /** A device or Fae within its customer, or a system job across all of them. */
    static Roleless withoutRole(PrincipalType type, CustomerScope scope) {
        return new Roleless(type, scope);
    }

    /** A background job that acts for nobody, across every customer. */
    static Roleless system() {
        return new Roleless(PrincipalType.SYSTEM, CustomerScope.allCustomers());
    }

    /**
     * A person, Mingo for a person, or an API key, with its role. Owner and Admin always hold every area at
     * Manage and every customer; only a person or Mingo holds the Owner role (a key never does).
     *
     * @param roleId a {@link BuiltInRole#getId()} or a custom role's document id
     */
    record WithRole(PrincipalType type, String roleId, AccessLevels levels, CustomerScope scope) implements Access {

        @Serial
        private static final long serialVersionUID = 1L;

        /** The types that hold a role. */
        private static final Set<PrincipalType> TYPES =
                EnumSet.of(PrincipalType.STAFF, PrincipalType.MINGO, PrincipalType.API_KEY);

        /** The types that may hold the Owner role. */
        private static final Set<PrincipalType> MAY_BE_OWNER = EnumSet.of(PrincipalType.STAFF, PrincipalType.MINGO);

        public WithRole {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(levels, "levels");
            Objects.requireNonNull(scope, "scope");
            if (!TYPES.contains(type)) {
                throw new IllegalArgumentException(type + " holds no role");
            }
            if (!StringUtils.hasText(roleId)) {
                throw new IllegalArgumentException(type + " needs a role");
            }
            BuiltInRole.byId(roleId).filter(BuiltInRole::isLocked).ifPresent(role -> requireLocked(role, type, levels, scope));
        }

        /** Owner and Admin: every area at its highest level, every customer, and the Owner only for a person or Mingo. */
        private static void requireLocked(BuiltInRole role, PrincipalType type, AccessLevels levels,
                                          CustomerScope scope) {
            if (!hasEverything(role, levels, scope)) {
                throw new IllegalArgumentException(role.getId() + " has every area at its highest level and every customer");
            }
            if (role == BuiltInRole.OWNER && !MAY_BE_OWNER.contains(type)) {
                throw new IllegalArgumentException(type + " cannot hold the Owner role");
            }
        }

        /** Whether the levels are the role's template and the scope is every customer. */
        private static boolean hasEverything(BuiltInRole role, AccessLevels levels, CustomerScope scope) {
            return levels.equals(role.getTemplateLevels()) && scope.all();
        }

        /** The built-in Owner. Package-private: services check a permission, never a role name. */
        boolean isOwner() {
            return BuiltInRole.OWNER.getId().equals(roleId);
        }

        /** Owner or Admin. Package-private for the same reason as {@link #isOwner()}. */
        boolean isAdmin() {
            return isOwner() || BuiltInRole.ADMIN.getId().equals(roleId);
        }

        /**
         * The type ({@code STAFF}, plus {@code MINGO} for Mingo), a permission per area the role sets, and
         * {@link Permissions#OWNERSHIP_TRANSFER} for the Owner in person, never through Mingo.
         */
        @Override
        public Set<String> authorities() {
            Set<String> authorities = new LinkedHashSet<>();
            authorities.add(type.authority());
            if (type == PrincipalType.MINGO) {
                authorities.add(PrincipalType.STAFF.authority());
            }
            authorities.addAll(levels.permissions());
            if (transfersOwnership()) {
                authorities.add(Permissions.OWNERSHIP_TRANSFER);
            }
            return authorities;
        }

        /** Only the Owner, in person. */
        private boolean transfersOwnership() {
            return isOwner() && type == PrincipalType.STAFF;
        }
    }

    /** A device, Fae or a system job: no role and no levels; its checks are the type authority alone. */
    record Roleless(PrincipalType type, CustomerScope scope) implements Access {

        @Serial
        private static final long serialVersionUID = 1L;

        /** The types that act without a role. */
        private static final Set<PrincipalType> TYPES =
                EnumSet.of(PrincipalType.DEVICE, PrincipalType.FAE, PrincipalType.SYSTEM);

        public Roleless {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(scope, "scope");
            if (!TYPES.contains(type)) {
                throw new IllegalArgumentException(type + " needs a role");
            }
        }

        @Override
        public AccessLevels levels() {
            return AccessLevels.none();
        }

        @Override
        public Set<String> authorities() {
            return Set.of(type.authority());
        }
    }
}
