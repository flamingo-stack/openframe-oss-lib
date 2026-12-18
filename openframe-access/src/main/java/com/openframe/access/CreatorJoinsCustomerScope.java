package com.openframe.access;

import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.access.ScopeAssignment;
import com.openframe.data.document.user.User;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.security.access.CustomerCreatedInScope;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;

import java.util.ArrayList;
import java.util.List;

/**
 * Decision 7: a customer a person limited to some customers creates is added to their stored scope, and their
 * cached access is evicted, so their next request already sees it. A person with every customer is left as is.
 */
@Slf4j
@RequiredArgsConstructor
public class CreatorJoinsCustomerScope {

    private final UserRepository userRepository;
    private final AccessCacheInvalidation invalidation;

    /** Adds the new customer to the creator's scope. */
    @EventListener
    public void onCustomerCreated(CustomerCreatedInScope created) {
        userRepository.findById(created.personId())
                .filter(user -> user.getAccess() != null && user.getAccess().isLimitedToCustomers())
                .ifPresent(user -> join(user, created.organizationId()));
    }

    private void join(User user, String organizationId) {
        AccessAssignment access = user.getAccess();
        ScopeAssignment scope = access.getScope();
        List<String> customers = new ArrayList<>(scope.getOrganizationIds() == null ? List.of() : scope.getOrganizationIds());
        if (customers.contains(organizationId)) {
            return;
        }
        customers.add(organizationId);
        scope.setOrganizationIds(customers);
        userRepository.save(user);
        invalidation.userChanged(user.getTenantId(), user.getId());
        log.info("Customer {} joined the scope of its creator {}", organizationId, user.getId());
    }
}
