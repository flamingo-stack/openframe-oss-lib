package com.openframe.api.security;

import com.openframe.api.dto.access.AccessAssignmentInput;
import com.openframe.api.dto.access.RoleView;
import com.openframe.api.dto.access.SetUserAccessInput;
import com.openframe.api.dto.user.UserResponse;
import com.openframe.api.exception.GrantNotAllowedException;
import com.openframe.api.exception.RoleNotFoundException;
import com.openframe.api.exception.UserNotFoundException;
import com.openframe.api.mapper.GraphQLAccessMapper;
import com.openframe.api.service.access.AccessSettingsService;
import com.openframe.api.service.access.MemberAssignment;
import com.openframe.api.service.access.RoleService;
import com.openframe.api.service.access.RolesFeature;
import com.openframe.api.service.access.UserAccessService;
import com.openframe.data.document.access.AccessPreset;
import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessLevels;
import com.openframe.security.access.Area;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.Level;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The grant rules (design doc #55, section 3), called from {@code @PreAuthorize} on role edits, employee access
 * edits, invitations, the default for new people and API key creation: every level at or below the caller's,
 * customers from the caller's only, never the caller themselves, never the Owner. The {@code can*} methods
 * answer true or throw {@link GrantNotAllowedException} with the reason; the {@code decide*} methods answer
 * without throwing, for the {@code canEdit} and {@code reason} fields and the pickers.
 */
@Component("grantRules")
@RequiredArgsConstructor
public class GrantRules {

    private final RoleService roleService;
    private final RolesFeature rolesFeature;
    private final AccessSettingsService accessSettingsService;
    private final UserRepository userRepository;
    private final GraphQLAccessMapper accessMapper;

    /** A new role: every level at or below the caller's. */
    public boolean canDefineRole(AccessLevels levels, Authentication authentication) {
        return allowed(withRole(authentication)
                .map(caller -> decideLevels(levels, caller))
                .orElseGet(GrantRules::noAccess));
    }

    /** An edit of a role: its current levels and the new ones (null keeps them) at or below the caller's. */
    public boolean canEditRole(String roleId, AccessLevels newLevels, Authentication authentication) {
        return allowed(withRole(authentication)
                .map(caller -> decideRoleEdit(roleId, newLevels, caller))
                .orElseGet(GrantRules::noAccess));
    }

    /** Deleting a role: its levels at or below the caller's. */
    public boolean canDeleteRole(String roleId, Authentication authentication) {
        return canEditRole(roleId, null, authentication);
    }

    /**
     * Giving a person a role and customers: the caller manages people, the person is not the caller, not the
     * Owner, active and not above the caller, and the role and customers are within the caller's.
     */
    public boolean canSetAccess(SetUserAccessInput input, Authentication authentication) {
        String userId = accessMapper.toUserId(input.getUserId());
        User target = userRepository.findById(userId).orElseThrow(() -> new UserNotFoundException(userId));
        CustomerScope scope = accessMapper.toScope(input.getCustomers());
        String callerId = CallerAccess.userId(authentication);
        return allowed(withRole(authentication)
                .map(caller -> firstRefusal(
                        decidePerson(target.getId(), target.getStatus(), UserAccessService.assignmentOf(target),
                                caller, callerId),
                        () -> decideAssignment(input.getRoleId(), scope, caller)))
                .orElseGet(GrantRules::noAccess));
    }

    /**
     * Inviting with a role and customers, or with the tenant's default when none is sent: the caller manages
     * people and the access is within theirs. With roles off the default is today's Admin.
     */
    public boolean canInvite(AccessAssignmentInput access, Authentication authentication) {
        return allowed(withRole(authentication)
                .map(caller -> firstRefusal(decideManagesPeople(caller), () -> decideInvitation(access, caller)))
                .orElseGet(GrantRules::noAccess));
    }

    /** The default for new people: the caller manages people and the preset is within theirs. */
    public boolean canSetDefault(AccessPreset preset, Authentication authentication) {
        return allowed(withRole(authentication)
                .map(caller -> firstRefusal(decideManagesPeople(caller), () -> decideAssignment(
                        preset.getRoleId(), AccessSettingsService.scopeOf(preset), caller)))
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
        if (Objects.equals(userId, CallerAccess.userId(authentication))) {
            return true;
        }
        User target = userRepository.findById(userId).orElseThrow(() -> new UserNotFoundException(userId));
        MemberAssignment assignment = UserAccessService.assignmentOf(target);
        boolean leftToTheService = assignment.isOwner() || target.getStatus() != UserStatus.ACTIVE;
        if (leftToTheService) {
            return true;
        }
        return allowed(decideEdit(target.getId(), target.getStatus(), assignment, authentication));
    }

    /** Whether the caller may change or remove the person on an employee row, and why not. */
    public GrantDecision decideEdit(UserResponse target, Authentication authentication) {
        MemberAssignment assignment = MemberAssignment.of(target.getAccess(), target.getRoles());
        UserStatus status = UserStatus.valueOf(target.getStatus());
        return decideEdit(target.getId(), status, assignment, authentication);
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

    private GrantDecision decideEdit(String targetId, UserStatus status, MemberAssignment assignment,
                                     Authentication authentication) {
        String callerId = CallerAccess.userId(authentication);
        return withRole(authentication)
                .map(caller -> decidePerson(targetId, status, assignment, caller, callerId))
                .orElseGet(GrantRules::noAccess);
    }

    /** The person may be changed by the caller: never themselves, never the Owner, active, not above them. */
    GrantDecision decidePerson(String targetId, UserStatus status, MemberAssignment target, Access.WithRole caller,
                               String callerId) {
        GrantDecision managesPeople = decideManagesPeople(caller);
        if (!managesPeople.isAllowed()) {
            return managesPeople;
        }
        if (Objects.equals(targetId, callerId)) {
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
        RoleView role = roleService.findRole(roleId).orElseThrow(() -> new RoleNotFoundException(roleId));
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
        return levels.isWithin(caller.levels())
                ? GrantDecision.allowed()
                : GrantDecision.refused(GrantRefusal.ROLE_ABOVE_YOURS);
    }

    /** The invitation's access, or the tenant's default for it; today's Admin while roles are off. */
    private GrantDecision decideInvitation(AccessAssignmentInput access, Access.WithRole caller) {
        if (access != null) {
            return decideAssignment(access.getRoleId(), accessMapper.toScope(access.getCustomers()), caller);
        }
        MemberAssignment assignment = accessSettingsService.defaultAssignment()
                .orElseGet(() -> MemberAssignment.of(BuiltInRole.ADMIN.getId(), CustomerScope.allCustomers()));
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

    private GrantDecision decideRoleEdit(String roleId, AccessLevels newLevels, Access.WithRole caller) {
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
        boolean holdsEverything = caller.levels().equals(AccessLevels.allManage()) && caller.scope().all();
        if (holdsEverything) {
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

    /** True, or the refusal thrown for {@code @PreAuthorize}. */
    static boolean allowed(GrantDecision decision) {
        if (!decision.isAllowed()) {
            throw new GrantNotAllowedException(decision.refusal());
        }
        return true;
    }
}
