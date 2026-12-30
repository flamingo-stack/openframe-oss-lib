package com.openframe.api.service;

import com.openframe.data.pinot.model.AuditEventQueryFilter;
import com.openframe.security.access.Access;
import com.openframe.security.access.AccessAuthentication;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CallerCustomers;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class AuditEventCustomerScopeTest {

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static void signInScopedTo(String... organizationIds) {
        AuthPrincipal principal = AuthPrincipal.builder().id("user-1").roles(List.of()).build();
        Access access = new Access.WithRole(PrincipalType.STAFF, BuiltInRole.READ_ONLY.getId(),
                BuiltInRole.READ_ONLY.getTemplateLevels(), CustomerScope.of(Set.of(organizationIds)));
        SecurityContextHolder.getContext().setAuthentication(new AccessAuthentication(principal, null, access));
    }

    @Test
    @DisplayName("Given a caller with every customer, when the audit filter is scoped, then it is unchanged")
    void unrestricted_keepsFilter() {
        AuditEventQueryFilter filter = AuditEventQueryFilter.builder().withoutOrganization(true).build();

        assertThat(AuditEventQueryFilterFactory.withinCallerCustomers(filter)).isSameAs(filter);
        assertThat(AuditEventQueryFilterFactory.isWithinCallerCustomers(null)).isTrue();
    }

    @Test
    @DisplayName("Given a caller limited to B, when the audit filter is scoped, then only B's events are asked for, none without a customer")
    void restricted_narrowsToOwnCustomers() {
        signInScopedTo("org-b");

        AuditEventQueryFilter scoped = AuditEventQueryFilterFactory.withinCallerCustomers(
                AuditEventQueryFilter.builder().organizationIds(List.of("org-a")).withoutOrganization(true).build());

        assertThat(scoped.getOrganizationIds()).containsExactly(CallerCustomers.NO_CUSTOMER);
        assertThat(scoped.isWithoutOrganization()).isFalse();
        assertThat(AuditEventQueryFilterFactory.withinCallerCustomers(AuditEventQueryFilter.builder().build())
                .getOrganizationIds()).containsExactly("org-b");
    }

    @Test
    @DisplayName("Given a caller limited to B, when one event is opened, then only B's events are inside")
    void restricted_byIdRead() {
        signInScopedTo("org-b");

        assertThat(AuditEventQueryFilterFactory.isWithinCallerCustomers("org-b")).isTrue();
        assertThat(AuditEventQueryFilterFactory.isWithinCallerCustomers("org-a")).isFalse();
        assertThat(AuditEventQueryFilterFactory.isWithinCallerCustomers(null)).isFalse();
    }
}
