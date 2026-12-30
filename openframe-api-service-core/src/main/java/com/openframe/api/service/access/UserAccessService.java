package com.openframe.api.service.access;

import com.openframe.api.exception.OperationNotAllowedException;
import com.openframe.api.exception.RoleConflictException;
import com.openframe.api.exception.UserNotFoundException;
import com.openframe.api.service.processor.UserProcessor;
import com.openframe.audit.Audited;
import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.data.service.TenantIdProvider;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

import static com.openframe.data.document.audit.AuditAction.USER_ACCESS_CHANGE;

/**
 * A person's role and customers (design doc #55, section 3). Who may change whom is the {@code grantRules} bean
 * on the operation; this service keeps the invariants (the Owner is never changed or given, only active people,
 * a role that exists, customers of the tenant) and applies the effects of every change.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserAccessService {

    private final UserRepository userRepository;
    private final RoleService roleService;
    private final RolesFeature rolesFeature;
    private final CustomerScopeService customerScopeService;
    private final AccessChangeEffects accessChangeEffects;
    private final UserProcessor userProcessor;
    private final TenantIdProvider tenantIdProvider;

    /**
     * The person with this id in this pod's tenant. Every id a caller sends goes through here: {@code findById} is
     * not tenant-filtered, so it would find a person of another tenant.
     *
     * @throws UserNotFoundException when the tenant has no such person
     */
    public User requirePerson(String userId) {
        return userRepository.findByTenantIdAndId(tenantIdProvider.getTenantId(), userId)
                .orElseThrow(() -> new UserNotFoundException(userId));
    }

    /** The role and customers {@code user} holds, stored or from the legacy roles. */
    public static MemberAssignment assignmentOf(User user) {
        List<String> legacy = UserRole.effective(user.getRoles()).stream().map(Enum::name).toList();
        return MemberAssignment.of(user.getAccess(), legacy);
    }

    /**
     * Gives a person a role and customers; Owner and Admin always get every customer. A change rewrites the
     * legacy roles, revokes the person's tokens, evicts their cached access and disables their keys now wider
     * than them. Giving what they already hold changes nothing.
     *
     * @throws UserNotFoundException         when the tenant has no such person
     * @throws OperationNotAllowedException  for the Owner, for the Owner role, or a person who is not active
     * @throws RoleConflictException         when the role is below Admin and roles are off, or customers are named
     *                                       while customer scope is off
     */
    @Audited(action = USER_ACCESS_CHANGE, targetId = "#userId")
    public User setAccess(String userId, String roleId, CustomerScope scope) {
        User user = requirePerson(userId);
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new OperationNotAllowedException("Only an active person's access can be changed");
        }
        MemberAssignment current = assignmentOf(user);
        if (current.isOwner()) {
            throw new OperationNotAllowedException("The Owner's access cannot be changed; transfer ownership instead");
        }
        MemberAssignment next = requireAssignable(roleId, scope);
        boolean alreadyHeld = next.equals(current) && user.getAccess() != null;
        if (alreadyHeld) {
            return user;
        }
        accessChangeEffects.assign(user, next.toAssignment());
        User saved = userRepository.save(user);
        log.info("User {} now holds role {} with {}", saved.getId(), next.roleId(),
                next.scope().all() ? "every customer" : next.scope().organizationIds().size() + " customers");
        userProcessor.postProcessUserUpdated(saved);
        accessChangeEffects.saved(saved);
        return saved;
    }

    /**
     * The role and customers, when they may be given to a person, an invitation or a key.
     *
     * @throws OperationNotAllowedException for the Owner role
     * @throws RoleConflictException        when the role is below Admin and roles are off, or customers are named
     *                                      while customer scope is off
     */
    public MemberAssignment requireAssignable(String roleId, CustomerScope scope) {
        if (BuiltInRole.OWNER.getId().equals(roleId)) {
            throw new OperationNotAllowedException("The Owner role is transferred, not given");
        }
        boolean belowAdmin = !BuiltInRole.ADMIN.getId().equals(roleId);
        if (belowAdmin && !rolesFeature.isEnabled()) {
            throw RoleConflictException.notEnabled();
        }
        roleService.requireRole(roleId);
        MemberAssignment assignment = MemberAssignment.of(roleId, scope);
        return new MemberAssignment(assignment.roleId(), requireCustomers(assignment.scope()));
    }

    /** Every customer, or named customers of the tenant while customer scope is on. */
    private CustomerScope requireCustomers(CustomerScope scope) {
        if (scope.all()) {
            return scope;
        }
        if (!rolesFeature.isCustomerScopeEnabled()) {
            throw RoleConflictException.customerScopeNotEnabled();
        }
        return customerScopeService.requireCustomers(scope.organizationIds());
    }
}
