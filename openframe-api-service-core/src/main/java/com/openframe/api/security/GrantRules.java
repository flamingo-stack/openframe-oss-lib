package com.openframe.api.security;

import com.openframe.api.service.user.InvitationService;
import com.openframe.api.dto.ApiKeyCustomers;
import com.openframe.api.dto.Role;
import com.openframe.api.dto.access.AccessAssignmentInput;
import com.openframe.api.dto.access.RoleView;
import com.openframe.api.dto.access.SetUserAccessInput;
import com.openframe.api.dto.user.UserResponse;
import com.openframe.api.exception.GrantNotAllowedException;
import com.openframe.api.mapper.GraphQLAccessMapper;
import com.openframe.api.service.ApiKeyService;
import com.openframe.api.service.access.AccessSettingsService;
import com.openframe.api.service.access.MemberAssignment;
import com.openframe.api.service.access.RoleService;
import com.openframe.api.service.access.RolesFeature;
import com.openframe.api.service.access.UserAccessService;
import com.openframe.data.document.access.AccessPreset;
import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserStatus;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessCheck;
import com.openframe.security.access.AccessLevels;
import com.openframe.security.access.Area;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.Level;
import com.openframe.security.access.Permissions;
import com.openframe.security.access.PrincipalType;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The grant rules (design doc #55, section 3), called from {@code @PreAuthorize} on role edits, employee access
 * edits, invitations, the default for new people and API key creation: every level at or below the caller's,
 * customers from the caller's only, never the caller themselves or the role they hold, never the Owner. The
 * {@code can*} methods answer true or throw {@link GrantNotAllowedException} with the reason; the {@code decide*}
 * methods answer without throwing, for the {@code canEdit} and {@code reason} fields and the pickers.
 */
@Component("grantRules")
@RequiredArgsConstructor
public class GrantRules {

    private final RoleService roleService;
    private final RolesFeature rolesFeature;
    private final AccessSettingsService accessSettingsService;
    private final UserAccessService userAccessService;
    private final GraphQLAccessMapper accessMapper;
    private final AccessCheck accessCheck;
    private final InvitationService invitationService;

    /** A new role: every level at or below the caller's. */
    public boolean canDefineRole(AccessLevels levels, Authentication authentication) {
        if (!managesPeople(authentication)) {
            return false;
        }
        return allowed(withRole(authentication)
                .map(caller -> decideLevels(levels, caller))
                .orElseGet(GrantRules::noAccess));
    }

    /**
     * An edit of a role: not the role the signed-in person holds, and its current levels and the new ones (null
     * keeps them) at or below the caller's.
     */
    public boolean canEditRole(String roleId, AccessLevels newLevels, Authentication authentication) {
        if (!managesPeople(authentication)) {
            return false;
        }
        return allowed(withRole(authentication)
                .map(caller -> firstRefusal(decideNotOwnRole(roleId, caller, authentication),
                        () -> decideRoleEdit(roleId, newLevels, caller)))
                .orElseGet(GrantRules::noAccess));
    }

    /** Deleting a role: not the role the signed-in person holds, and its levels at or below the caller's. */
    public boolean canDeleteRole(String roleId, Authentication authentication) {
        return canEditRole(roleId, null, authentication);
    }

    /**
     * Giving a person a role and customers: the caller manages people, the person is not the caller, not the
     * Owner, active and not above the caller, and the role and customers are within the caller's.
     */
    public boolean canSetAccess(SetUserAccessInput input, Authentication authentication) {
        if (!managesPeople(authentication)) {
            return false;
        }
        String userId = accessMapper.toUserId(input.getUserId());
        User target = userAccessService.requirePerson(userId);
        CustomerScope scope = accessMapper.toScope(input.getCustomers());
        boolean self = CallerAccess.isCaller(authentication, target.getId());
        return allowed(withRole(authentication)
                .map(caller -> firstRefusal(
                        decidePerson(self, target.getStatus(), UserAccessService.assignmentOf(target), caller),
                        () -> decideAssignment(input.getRoleId(), scope, caller)))
                .orElseGet(GrantRules::noAccess));
    }

    /**
     * Inviting with a role and customers, or with the tenant's default when none is sent: the caller manages
     * people and the access is within theirs. With roles off the default is today's Admin.
     */
    public boolean canInvite(AccessAssignmentInput access, Authentication authentication) {
        if (!managesPeople(authentication)) {
            return false;
        }
        return allowed(withRole(authentication)
                .map(caller -> firstRefusal(decideManagesPeople(caller), () -> decideInvitation(access, caller)))
                .orElseGet(GrantRules::noAccess));
    }

    /**
     * Inviting over REST ({@code POST /invitations}): a body that names roles invites an Admin (Admin is the only
     * role it can name), so the caller must be allowed to grant Admin; a body without roles gets the tenant's
     * default, as {@link #canInvite} with no access. Without this a custom role with Users Manage could mint Admins
     * through REST while GraphQL refuses it.
     */
    public boolean canInviteOverRest(List<Role> roles, Authentication authentication) {
        if (roles == null || roles.isEmpty()) {
            return canInvite(null, authentication);
        }
        if (!managesPeople(authentication)) {
            return false;
        }
        return allowed(withRole(authentication)
                .map(caller -> firstRefusal(decideManagesPeople(caller), () -> decideAssignment(
                        BuiltInRole.ADMIN.getId(), CustomerScope.allCustomers(), caller)))
                .orElseGet(GrantRules::noAccess));
    }

    /**
     * Resending an expired invitation issues its stored access again, so it follows the invitation rules: the caller
     * manages people and the stored role and customers are within theirs. An invitation from before roles names
     * Admin, so resending it needs the right to grant Admin, as naming Admin over REST does. An invitation the tenant
     * does not have is left to the operation, which reports it.
     */
    public boolean canResendInvitation(String invitationId, Authentication authentication) {
        if (!managesPeople(authentication)) {
            return false;
        }
        Optional<MemberAssignment> stored = invitationService.storedAccessOf(accessMapper.toInvitationId(invitationId));
        return allowed(withRole(authentication)
                .map(caller -> firstRefusal(decideManagesPeople(caller), () -> stored
                        .filter(assignment -> !MemberAssignment.NO_ROLE.equals(assignment.roleId()))
                        .map(assignment -> decideAssignment(assignment.roleId(), assignment.scope(), caller))
                        .orElseGet(GrantDecision::allowed)))
                .orElseGet(GrantRules::noAccess));
    }

    /** The default for new people: the caller manages people and the preset is within theirs. */
    public boolean canSetDefault(AccessPreset preset, Authentication authentication) {
        if (!managesPeople(authentication)) {
            return false;
        }
        return allowed(withRole(authentication)
                .map(caller -> firstRefusal(decideManagesPeople(caller), () -> decideAssignment(
                        preset.getRoleId(), AccessSettingsService.scopeOf(preset), caller)))
                .orElseGet(GrantRules::noAccess));
    }

    /**
     * Creating an API key: API keys View (it works on one's own keys), and a key with its own role is never Owner,
     * only Admin while roles are off, and within the caller's levels and customers. A key without a role follows
     * its owner and is never wider.
     */
    public boolean canGrantKey(String roleId, ApiKeyCustomers customers, Authentication authentication) {
        if (!accessCheck.has(authentication, Permissions.API_KEYS_VIEW)) {
            return false;
        }
        if (!StringUtils.hasText(roleId)) {
            return true;
        }
        return allowed(withRole(authentication)
                .map(caller -> decideAssignment(roleId, ApiKeyService.scopeOf(customers), caller))
                .orElseGet(GrantRules::noAccess));
    }

    /** Removing a person, by global id: see {@link #canRemoveUserById}. */
    public boolean canRemoveUser(String globalUserId, Authentication authentication) {
        return canRemoveUserById(accessMapper.toUserId(globalUserId), authentication);
    }

    /**
     * Removing a person: anyone may remove their own account; anyone else needs to manage people and the person
     * not above them. The Owner and a person no longer active are left to the service, which refuses or ignores
     * them as before, so their answers do not change.
     */
    public boolean canRemoveUserById(String userId, Authentication authentication) {
        if (CallerAccess.isCaller(authentication, userId)) {
            return true;
        }
        if (!managesPeople(authentication)) {
            return false;
        }
        User target = userAccessService.requirePerson(userId);
        MemberAssignment assignment = UserAccessService.assignmentOf(target);
        boolean leftToTheService = assignment.isOwner() || target.getStatus() != UserStatus.ACTIVE;
        if (leftToTheService) {
            return true;
        }
        return allowed(decideEdit(false, target.getStatus(), assignment, authentication));
    }

    /** Whether the caller may change the role and customers of the person on an employee row, and why not. */
    public GrantDecision decideEdit(UserResponse target, Authentication authentication) {
        MemberAssignment assignment = MemberAssignment.of(target.getAccess(), target.getRoles());
        UserStatus status = UserStatus.valueOf(target.getStatus());
        boolean self = CallerAccess.isCaller(authentication, target.getId());
        return decideEdit(self, status, assignment, authentication);
    }

    /**
     * Whether the caller may remove the person on an employee row, as {@code deleteUser} answers: their own
     * account unless they are the Owner, anyone else as {@link #decideEdit} allows.
     */
    public GrantDecision decideRemove(UserResponse target, Authentication authentication) {
        boolean self = CallerAccess.isCaller(authentication, target.getId());
        if (!self) {
            return decideEdit(target, authentication);
        }
        boolean owner = MemberAssignment.of(target.getAccess(), target.getRoles()).isOwner();
        return owner ? GrantDecision.refused(GrantRefusal.OWNER) : GrantDecision.allowed();
    }

    /**
     * Whether the caller may read the pickers: they give people access (Users and roles Manage) or create API keys
     * (API keys View, which works on one's own keys).
     */
    public boolean canPickGrants(Authentication authentication) {
        return managesPeople(authentication) || accessCheck.has(authentication, Permissions.API_KEYS_VIEW);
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

    private GrantDecision decideEdit(boolean self, UserStatus status, MemberAssignment assignment,
                                     Authentication authentication) {
        return withRole(authentication)
                .map(caller -> decidePerson(self, status, assignment, caller))
                .orElseGet(GrantRules::noAccess);
    }

    /** The person may be changed by the caller: never themselves, never the Owner, active, not above them. */
    GrantDecision decidePerson(boolean self, UserStatus status, MemberAssignment target, Access.WithRole caller) {
        GrantDecision managesPeople = decideManagesPeople(caller);
        if (!managesPeople.isAllowed()) {
            return managesPeople;
        }
        if (self) {
            return GrantDecision.refused(GrantRefusal.SELF);
        }
        if (target.isOwner()) {
            return GrantDecision.refused(GrantRefusal.OWNER);
        }
        if (status != UserStatus.ACTIVE) {
            return GrantDecision.refused(GrantRefusal.NOT_ACTIVE);
        }
        return isWithinCaller(target, caller)
                ? GrantDecision.allowed()
                : GrantDecision.refused(GrantRefusal.ABOVE_YOUR_ACCESS);
    }

    /** A role and customers to give: not Owner, offered while roles are off, within the caller's. */
    GrantDecision decideAssignment(String roleId, CustomerScope scope, Access.WithRole caller) {
        if (BuiltInRole.OWNER.getId().equals(roleId)) {
            return GrantDecision.refused(GrantRefusal.OWNER);
        }
        if (isOfferedOnlyWithRoles(roleId)) {
            return GrantDecision.refused(GrantRefusal.ROLES_NOT_ENABLED);
        }
        RoleView role = roleService.requireRole(roleId);
        return firstRefusal(decideRole(role, caller),
                () -> decideScope(MemberAssignment.of(roleId, scope).scope(), caller));
    }

    /** Whether the caller may give {@code role}: not Owner, offered while the flag is off, levels within theirs. */
    GrantDecision decideRole(RoleView role, Access.WithRole caller) {
        if (BuiltInRole.OWNER.getId().equals(role.id())) {
            return GrantDecision.refused(GrantRefusal.OWNER);
        }
        if (isOfferedOnlyWithRoles(role.id())) {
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

    static GrantDecision decideLevels(AccessLevels levels, Access.WithRole caller) {
        if (holdsEverything(caller)) {
            return GrantDecision.allowed();
        }
        return levels.isWithin(caller.levels())
                ? GrantDecision.allowed()
                : GrantDecision.refused(GrantRefusal.ROLE_ABOVE_YOURS);
    }

    /** The invitation's access, or the tenant's default for it; today's Admin while roles are off. */
    private GrantDecision decideInvitation(AccessAssignmentInput access, Access.WithRole caller) {
        if (access != null) {
            return decideAssignment(access.getRoleId(), accessMapper.toScope(access.getCustomers()), caller);
        }
        MemberAssignment assignment = accessSettingsService.appliesDefault()
                ? accessSettingsService.defaultAssignment()
                : MemberAssignment.of(BuiltInRole.ADMIN.getId(), CustomerScope.allCustomers());
        return decideAssignment(assignment.roleId(), assignment.scope(), caller);
    }

    /** A role below Admin while the roles flag is off: not offered. */
    private boolean isOfferedOnlyWithRoles(String roleId) {
        boolean belowAdmin = !BuiltInRole.ADMIN.getId().equals(roleId);
        return belowAdmin && !rolesFeature.isEnabled();
    }

    private static GrantDecision decideManagesPeople(Access.WithRole caller) {
        return caller.has(Area.USERS_AND_ROLES, Level.MANAGE)
                ? GrantDecision.allowed()
                : GrantDecision.refused(GrantRefusal.NO_PERMISSION);
    }

    /**
     * Nobody edits or deletes the role they hold, Owner and Admin included through any role that is not locked
     * (a custom role with every area at its highest level holds everything, so this comes first). Owner and Admin
     * themselves are locked and left to the service, which refuses them as before. For an API key the role is its
     * owner's: the key acts for the person. A key with a role of its own may still edit that role, within the
     * key's levels, since no person holds it through the key.
     */
    private GrantDecision decideNotOwnRole(String roleId, Access.WithRole caller, Authentication authentication) {
        if (isLeftToTheService(roleId)) {
            return GrantDecision.allowed();
        }
        return roleId.equals(ownRoleId(caller, authentication))
                ? GrantDecision.refused(GrantRefusal.OWN_ROLE)
                : GrantDecision.allowed();
    }

    /**
     * Whether the own-role rule skips {@code roleId}: Owner and Admin are locked and the service refuses any edit
     * of them, and a blank id is a role no one holds, which the service reports as not found.
     */
    private static boolean isLeftToTheService(String roleId) {
        boolean locked = BuiltInRole.byId(roleId).map(BuiltInRole::isLocked).orElse(false);
        return locked || !StringUtils.hasText(roleId);
    }

    /**
     * The role the signed-in person holds: the caller's own for a person or Mingo acting for one, the owner's stored
     * role for an API key.
     */
    private String ownRoleId(Access.WithRole caller, Authentication authentication) {
        if (caller.type() != PrincipalType.API_KEY) {
            return caller.roleId();
        }
        User owner = userAccessService.requirePerson(CallerAccess.requireUserId(authentication));
        return UserAccessService.assignmentOf(owner).roleId();
    }

    private GrantDecision decideRoleEdit(String roleId, AccessLevels newLevels, Access.WithRole caller) {
        if (holdsEverything(caller)) {
            return GrantDecision.allowed();
        }
        RoleView role = roleService.requireRole(roleId);
        GrantDecision current = decideLevels(role.levels(), caller);
        boolean nothingMoreToCheck = !current.isAllowed() || newLevels == null;
        if (nothingMoreToCheck) {
            return current;
        }
        return decideLevels(newLevels, caller);
    }

    /** Whether the person's role and customers are inside the caller's; an Admin or Owner holds everything. */
    private boolean isWithinCaller(MemberAssignment target, Access.WithRole caller) {
        if (holdsEverything(caller)) {
            return true;
        }
        return roleService.levelsOf(target.roleId()).isWithin(caller.levels())
                && target.scope().isWithin(caller.scope());
    }

    /** The first decision when it refuses; otherwise the second, worked out only then. */
    private static GrantDecision firstRefusal(GrantDecision first, Supplier<GrantDecision> second) {
        return first.isAllowed() ? second.get() : first;
    }

    private static GrantDecision noAccess() {
        return GrantDecision.refused(GrantRefusal.NO_ACCESS);
    }

    static Optional<Access.WithRole> withRole(Authentication authentication) {
        return CallerAccess.withRole(authentication);
    }

    /** Owner or Admin: every area at its highest level and every customer, so any role and customers are within theirs. */
    static boolean holdsEverything(Access.WithRole caller) {
        return caller.levels().equals(AccessLevels.highest()) && caller.scope().all();
    }

    /** Users and roles Manage, through the access role hierarchy (the legacy bridge included). */
    private boolean managesPeople(Authentication authentication) {
        return accessCheck.has(authentication, Permissions.USERS_AND_ROLES_MANAGE);
    }

    /** True, or the refusal thrown for {@code @PreAuthorize}. */
    static boolean allowed(GrantDecision decision) {
        if (!decision.isAllowed()) {
            throw new GrantNotAllowedException(decision.refusal());
        }
        return true;
    }
}
