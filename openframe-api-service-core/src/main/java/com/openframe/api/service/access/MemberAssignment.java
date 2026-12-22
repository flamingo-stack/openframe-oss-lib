package com.openframe.api.service.access;

import com.openframe.access.AccessMapper;
import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.access.ScopeAssignment;
import com.openframe.data.document.access.ScopeType;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.repository.access.EffectiveRoleStage;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * The role and customers a person or an invitation holds: their stored assignment, or without one what the
 * legacy {@code roles} mean (Owner, Admin, or nothing), as the resolver reads them.
 *
 * @param roleId the role id; {@link #NO_ROLE} when the legacy roles grant nothing
 * @param scope  the customers; every customer for Owner and Admin
 */
public record MemberAssignment(String roleId, CustomerScope scope) {

    /** A person with neither an assignment nor a legacy role. */
    public static final String NO_ROLE = "NONE";

    /**
     * From a stored assignment, or the legacy role names when there is none. The role holder counts apply the same
     * rule in MongoDB ({@link EffectiveRoleStage}); change both together.
     */
    public static MemberAssignment of(AccessAssignment access, Collection<String> legacyRoles) {
        if (access == null || !StringUtils.hasText(access.getRoleId())) {
            return legacy(legacyRoles);
        }
        return of(access.getRoleId(), AccessMapper.scopeOf(access.getScope()));
    }

    /** Owner and Admin always hold every customer, whatever was sent. */
    public static MemberAssignment of(String roleId, CustomerScope scope) {
        boolean locked = BuiltInRole.byId(roleId).map(BuiltInRole::isLocked).orElse(false);
        return new MemberAssignment(roleId, locked ? CustomerScope.allCustomers() : scope);
    }

    /** Whether this is the Owner. */
    public boolean isOwner() {
        return BuiltInRole.OWNER.getId().equals(roleId);
    }

    /** The assignment to store. */
    public AccessAssignment toAssignment() {
        ScopeAssignment stored = scope.all()
                ? ScopeAssignment.allCustomers()
                : ScopeAssignment.builder().type(ScopeType.ORGANIZATIONS)
                        .organizationIds(new ArrayList<>(scope.organizationIds())).build();
        return AccessAssignment.builder().roleId(roleId).scope(stored).build();
    }

    private static MemberAssignment legacy(Collection<String> legacyRoles) {
        List<String> roles = legacyRoles == null ? List.of() : List.copyOf(legacyRoles);
        if (roles.contains(UserRole.OWNER.name())) {
            return new MemberAssignment(BuiltInRole.OWNER.getId(), CustomerScope.allCustomers());
        }
        if (roles.contains(UserRole.ADMIN.name())) {
            return new MemberAssignment(BuiltInRole.ADMIN.getId(), CustomerScope.allCustomers());
        }
        return new MemberAssignment(NO_ROLE, CustomerScope.of(Set.of()));
    }
}
