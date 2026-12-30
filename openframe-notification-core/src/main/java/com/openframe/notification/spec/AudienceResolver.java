package com.openframe.notification.spec;

import com.openframe.data.document.access.ScopeAssignment;
import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.repository.user.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Turns an {@link Audience} into recipients. A role marker ({@code allActive}) reaches people with every customer,
 * and a person limited to some customers only when the audience names one of their customers
 * ({@link Audience#forCustomer}) or ignores customers ({@link Audience#allActiveAdminsWhateverTheirCustomers}), so
 * nobody is told about another customer's ticket, device or incident (design doc #55, section 5). People named
 * explicitly (an assignee, a requester) are kept, except that an audience about some customers drops a named person
 * limited to none of them: assigned another customer's ticket, they cannot open it, so its number and title must not
 * reach them in the bell, a push or an email either.
 */
@Component
public class AudienceResolver {

    private final UserRepository userRepository;
    /** Enforce: roles below Admin and customer scope shape the recipients; off and shadow keep today's set. */
    private final boolean enforced;

    /** Applies customer scope, as in {@code openframe.access.mode=enforce}. */
    public AudienceResolver(UserRepository userRepository) {
        this(userRepository, "enforce");
    }

    /** Roles and customer scope shape recipients only in enforce, like the Mongo filter; off and shadow keep today's set. */
    @Autowired
    public AudienceResolver(UserRepository userRepository,
                            @Value("${openframe.access.mode:off}") String accessMode) {
        this.userRepository = userRepository;
        this.enforced = "enforce".equalsIgnoreCase(accessMode == null ? "" : accessMode.trim());
    }

    public Recipients resolve(Audience declared) {
        Set<String> users = new LinkedHashSet<>(named(declared));
        if (!declared.activeRoles.isEmpty()) {
            Set<UserRole> granted = UserRole.grantedFor(declared.activeRoles);
            // A List, not the EnumSet: the callers' tests stub the repository with anyList().
            List<UserRole> grantedList = List.copyOf(granted);
            Set<String> byRole = resolveActive(grantedList, declared);
            users.addAll(byRole);
        }
        users.removeAll(declared.excludedUserIds);
        return Recipients.of(users, declared.machineIds, declared.customers);
    }

    /**
     * The people the audience names, without those limited to customers none of which the audience is about. An
     * audience about no customer keeps them all: a ticket without a customer is still its assignee's. An id with no
     * stored person is kept, as before, since nobody reads what it is sent.
     */
    private Set<String> named(Audience declared) {
        if (!enforced || declared.ignoresCustomerScope || declared.customers.isEmpty() || declared.userIds.isEmpty()) {
            return declared.userIds;
        }
        Set<String> kept = new LinkedHashSet<>(declared.userIds);
        for (User user : userRepository.findAllById(declared.userIds)) {
            if (!reaches(user, declared)) {
                kept.remove(user.getId());
            }
        }
        return kept;
    }

    /**
     * The active people a role marker names. The Owner marker is the legacy OWNER holders: the Owner keeps that role.
     * The Admin marker is every staff member: the legacy ADMIN/OWNER holders and, since roles (design doc #55,
     * section 3), everyone with a role assignment, whose legacy roles are empty below Admin (a Technician, a
     * Read-only person, a custom role). Outside enforce only the legacy roles count, as before roles.
     */
    private Set<String> resolveActive(List<UserRole> roles, Audience declared) {
        List<User> people = enforced && roles.contains(UserRole.ADMIN)
                ? userRepository.findStaffByLegacyRolesInOrAssignedAndStatus(roles, UserStatus.ACTIVE)
                : userRepository.findByRolesInAndStatus(roles, UserStatus.ACTIVE);
        Set<String> ids = new LinkedHashSet<>();
        for (User user : people) {
            String id = user.getId();
            if (id != null && reaches(user, declared)) {
                ids.add(id);
            }
        }
        return ids;
    }

    /**
     * People with every customer always; a person limited to some customers when the broadcast ignores customers
     * or is about one of theirs.
     */
    private boolean reaches(User user, Audience declared) {
        if (!enforced || declared.ignoresCustomerScope || user.getAccess() == null || !user.getAccess().isLimitedToCustomers()) {
            return true;
        }
        ScopeAssignment scope = user.getAccess().getScope();
        List<String> theirs = scope.getOrganizationIds() == null ? List.of() : scope.getOrganizationIds();
        return theirs.stream().anyMatch(declared.customers::contains);
    }
}
