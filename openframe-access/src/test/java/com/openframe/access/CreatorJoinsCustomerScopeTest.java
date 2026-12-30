package com.openframe.access;

import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.access.ScopeAssignment;
import com.openframe.data.document.access.ScopeType;
import com.openframe.data.document.user.User;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.security.access.CustomerCreatedInScope;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CreatorJoinsCustomerScopeTest {

    private final UserRepository users = mock(UserRepository.class);
    private final AccessCacheInvalidation invalidation = mock(AccessCacheInvalidation.class);
    private final CreatorJoinsCustomerScope listener = new CreatorJoinsCustomerScope(users, invalidation);

    private static User person(String roleId, ScopeType type, String... organizationIds) {
        User user = new User();
        user.setId("user-1");
        user.setTenantId("tenant-1");
        user.setAccess(AccessAssignment.builder().roleId(roleId)
                .scope(ScopeAssignment.builder().type(type).organizationIds(new ArrayList<>(List.of(organizationIds))).build())
                .build());
        return user;
    }

    @Test
    @DisplayName("Given a technician limited to A, when they create customer C, then C joins their scope and their access is evicted")
    void limitedCreator_joinsTheNewCustomer() {
        User technician = person("TECHNICIAN", ScopeType.ORGANIZATIONS, "org-a");
        when(users.findById("user-1")).thenReturn(Optional.of(technician));
        when(users.addCustomerToScope("user-1", "org-c")).thenReturn(true);

        listener.onCustomerCreated(new CustomerCreatedInScope("user-1", "org-c"));

        verify(users).addCustomerToScope("user-1", "org-c");
        verify(users, never()).save(any());
        verify(invalidation).userChanged("tenant-1", "user-1");
    }

    @Test
    @DisplayName("Given a person with every customer or a locked Admin, when they create a customer, then nothing is stored")
    void everyCustomer_unchanged() {
        when(users.findById("user-1")).thenReturn(Optional.of(person("TECHNICIAN", ScopeType.ALL)));
        listener.onCustomerCreated(new CustomerCreatedInScope("user-1", "org-c"));

        when(users.findById("user-1")).thenReturn(Optional.of(person("ADMIN", ScopeType.ORGANIZATIONS, "org-a")));
        listener.onCustomerCreated(new CustomerCreatedInScope("user-1", "org-c"));

        verify(users, never()).addCustomerToScope(any(), any());
    }
}
