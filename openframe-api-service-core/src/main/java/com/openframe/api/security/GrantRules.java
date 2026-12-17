package com.openframe.api.security;

import com.openframe.api.dto.access.RoleView;
import com.openframe.api.exception.GrantNotAllowedException;
import com.openframe.api.service.access.RoleService;
import com.openframe.api.service.access.RolesFeature;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessCheck;
import com.openframe.security.access.AccessLevels;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.Permissions;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The grant rules (design doc #55, section 3), called from {@code @PreAuthorize} on role edits, employee access
 * edits, invitations and API key creation: every level at or below the caller's, customers from the caller's
 * only, never the caller themselves, never the Owner. The {@code can*} methods answer true or throw
 * {@link GrantNotAllowedException} with the reason; the {@code decide*} methods answer without throwing, for the
 * {@code canEdit} and {@code reason} fields and the pickers.
 */
@Component("grantRules")
@RequiredArgsConstructor
public class GrantRules {

    private final RoleService roleService;
    private final RolesFeature rolesFeature;
    private final AccessCheck accessCheck;

    /** A new role: Users and roles Manage, and every level at or below the caller's. */
    public boolean canDefineRole(AccessLevels levels, Authentication authentication) {
        if (!accessCheck.has(authentication, Permissions.USERS_AND_ROLES_MANAGE)) {
            return false;
        }
        return allowed(withRole(authentication)
                .map(caller -> decideLevels(levels, caller))
                .orElseGet(() -> GrantDecision.refused(GrantRefusal.NO_ACCESS)));
    }

    /**
     * An edit of a role: Users and roles Manage, and its current levels and the new ones (null keeps them) at or
     * below the caller's.
     */
    public boolean canEditRole(String roleId, AccessLevels newLevels, Authentication authentication) {
        if (!accessCheck.has(authentication, Permissions.USERS_AND_ROLES_MANAGE)) {
            return false;
        }
        return allowed(withRole(authentication)
                .map(caller -> decideRoleEdit(roleId, newLevels, caller))
                .orElseGet(() -> GrantDecision.refused(GrantRefusal.NO_ACCESS)));
    }

    /** Deleting a role: Users and roles Manage, and its levels at or below the caller's. */
    public boolean canDeleteRole(String roleId, Authentication authentication) {
        return canEditRole(roleId, null, authentication);
    }

    /**
     * Whether the caller may read the pickers: they give people access (Users and roles Manage) or create API keys
     * (API keys View, which works on one's own keys).
     */
    public boolean canPickGrants(Authentication authentication) {
        return accessCheck.has(authentication, Permissions.USERS_AND_ROLES_MANAGE)
                || accessCheck.has(authentication, Permissions.API_KEYS_VIEW);
    }

    /**
     * The roles the caller may give to a person, an invitation or an API key: never Owner, every level at or
     * below the caller's, and only Admin while the roles flag is off.
     */
    public List<RoleView> grantableRoles(Authentication authentication) {
        return withRole(authentication)
                .map(caller -> roleService.listRoles().stream()
                        .filter(role -> decideRole(role, caller).isAllowed())
                        .toList())
                .orElseGet(List::of);
    }

    /** The customers the caller may give: their own. None for a caller without a role. */
    public CustomerScope grantableCustomers(Authentication authentication) {
        return withRole(authentication)
                .map(Access::scope)
                .orElseGet(() -> CustomerScope.of(Set.of()));
    }

    /** Whether the caller may give {@code role}: not Owner, offered while the flag is off, levels within theirs. */
    GrantDecision decideRole(RoleView role, Access.WithRole caller) {
        if (BuiltInRole.OWNER.getId().equals(role.id())) {
            return GrantDecision.refused(GrantRefusal.OWNER);
        }
        if (!rolesFeature.isEnabled() && !BuiltInRole.ADMIN.getId().equals(role.id())) {
            return GrantDecision.refused(GrantRefusal.ROLES_NOT_ENABLED);
        }
        return decideLevels(role.levels(), caller);
    }

    /** Whether the caller may give {@code scope}: inside their own customers. */
    static GrantDecision decideScope(CustomerScope scope, Access.WithRole caller) {
        return scope.isWithin(caller.scope())
                ? GrantDecision.allowed()
                : GrantDecision.refused(GrantRefusal.CUSTOMERS_OUTSIDE_YOURS);
    }

    private GrantDecision decideRoleEdit(String roleId, AccessLevels newLevels, Access.WithRole caller) {
        if (holdsEverything(caller)) {
            return GrantDecision.allowed();
        }
        RoleView role = roleService.requireRole(roleId);
        GrantDecision current = decideLevels(role.levels(), caller);
        if (!current.isAllowed() || newLevels == null) {
            return current;
        }
        return decideLevels(newLevels, caller);
    }

    static GrantDecision decideLevels(AccessLevels levels, Access.WithRole caller) {
        if (holdsEverything(caller)) {
            return GrantDecision.allowed();
        }
        return levels.isWithin(caller.levels())
                ? GrantDecision.allowed()
                : GrantDecision.refused(GrantRefusal.ROLE_ABOVE_YOURS);
    }

    /** Owner or Admin: every area at Manage and every customer, so any role and customers are within theirs. */
    static boolean holdsEverything(Access.WithRole caller) {
        return caller.levels().equals(AccessLevels.allManage()) && caller.scope().all();
    }

    static Optional<Access.WithRole> withRole(Authentication authentication) {
        return CallerAccess.withRole(authentication);
    }

    /** True, or the refusal thrown for {@code @PreAuthorize}. */
    static boolean allowed(GrantDecision decision) {
        if (!decision.isAllowed()) {
            throw new GrantNotAllowedException(decision.refusal());
        }
        return true;
    }
}
