package com.openframe.notification.spec;

import com.openframe.data.document.access.ScopeAssignment;
import com.openframe.data.document.user.User;
import com.openframe.data.document.user.UserRole;
import com.openframe.data.document.user.UserStatus;
import com.openframe.data.repository.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Turns an {@link Audience} into recipients. A role marker ({@code allActive}) reaches people with every customer,
 * and a person limited to some customers only when the audience names one of their customers
 * ({@link Audience#forCustomer}) or ignores customers ({@link Audience#allActiveAdminsWhateverTheirCustomers}), so
 * nobody is told about another customer's ticket, device or incident (design doc #55, section 5). People named
 * explicitly (an assignee, a requester) are kept.
 */
@Component
@RequiredArgsConstructor
public class AudienceResolver {

    private final UserRepository userRepository;

    public Recipients resolve(Audience declared) {
        Set<String> users = new LinkedHashSet<>(declared.userIds);
        if (!declared.activeRoles.isEmpty()) {
            Set<UserRole> granted = UserRole.grantedFor(declared.activeRoles);
            // A List, not the EnumSet: the callers' tests stub the repository with anyList().
            List<UserRole> grantedList = List.copyOf(granted);
            Set<String> byRole = resolveActive(grantedList, declared);
            users.addAll(byRole);
        }
        users.removeAll(declared.excludedUserIds);
        return Recipients.of(users, declared.machineIds);
    }

    private Set<String> resolveActive(List<UserRole> roles, Audience declared) {
        Set<String> ids = new LinkedHashSet<>();
        for (User user : userRepository.findByRolesInAndStatus(roles, UserStatus.ACTIVE)) {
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
    private static boolean reaches(User user, Audience declared) {
        if (declared.ignoresCustomerScope || user.getAccess() == null || !user.getAccess().isLimitedToCustomers()) {
            return true;
        }
        ScopeAssignment scope = user.getAccess().getScope();
        List<String> theirs = scope.getOrganizationIds() == null ? List.of() : scope.getOrganizationIds();
        return theirs.stream().anyMatch(declared.customers::contains);
    }
}
