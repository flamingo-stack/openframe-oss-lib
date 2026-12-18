package com.openframe.access;

import com.openframe.security.access.Access;
import com.openframe.security.access.AccessAuthentication;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class SecurityContextCustomerScopeTest {

    private final SecurityContextCustomerScope provider = new SecurityContextCustomerScope();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static void signIn(Access access) {
        AuthPrincipal principal = AuthPrincipal.builder().id("user-1").roles(List.of()).build();
        SecurityContextHolder.getContext().setAuthentication(new AccessAuthentication(principal, null, access));
    }

    private static Access.WithRole technician(PrincipalType type, CustomerScope scope) {
        return new Access.WithRole(type, BuiltInRole.TECHNICIAN.getId(), BuiltInRole.TECHNICIAN.getTemplateLevels(),
                scope);
    }

    @Test
    @DisplayName("Given a technician limited to customer A, when the scope is asked, then it is A only")
    void scopedPerson_isRestricted() {
        signIn(technician(PrincipalType.STAFF, CustomerScope.of(Set.of("org-a"))));

        assertThat(provider.restriction()).contains(Set.of("org-a"));
    }

    @Test
    @DisplayName("Given Mingo or an API key limited to customer A, when the scope is asked, then it is A only")
    void scopedMingoAndKey_areRestricted() {
        signIn(technician(PrincipalType.MINGO, CustomerScope.of(Set.of("org-a"))));
        assertThat(provider.restriction()).contains(Set.of("org-a"));

        signIn(technician(PrincipalType.API_KEY, CustomerScope.of(Set.of("org-a"))));
        assertThat(provider.restriction()).contains(Set.of("org-a"));
    }

    @Test
    @DisplayName("Given an Admin or a technician with every customer, when the scope is asked, then there is no restriction")
    void allCustomers_isNotRestricted() {
        signIn(Access.staff(BuiltInRole.ADMIN));
        assertThat(provider.restriction()).isEmpty();

        signIn(technician(PrincipalType.STAFF, CustomerScope.allCustomers()));
        assertThat(provider.restriction()).isEmpty();
    }

    @Test
    @DisplayName("Given a person with no customer at all, when the scope is asked, then the restriction is empty, matching nothing")
    void noCustomer_isRestrictedToNothing() {
        signIn(technician(PrincipalType.STAFF, CustomerScope.of(Set.of())));

        assertThat(provider.restriction()).contains(Set.of());
    }

    @Test
    @DisplayName("Given a device, a system job or no authentication, when the scope is asked, then there is no restriction")
    void rolelessOrAnonymous_isNotRestricted() {
        signIn(Access.withoutRole(PrincipalType.DEVICE, CustomerScope.of(Set.of())));
        assertThat(provider.restriction()).isEmpty();

        signIn(Access.system());
        assertThat(provider.restriction()).isEmpty();

        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("x", "y"));
        assertThat(provider.restriction()).isEmpty();

        SecurityContextHolder.clearContext();
        assertThat(provider.restriction()).isEmpty();
    }

    @Test
    @DisplayName("Given a write outside the scope, when the error is built, then it is an access denial")
    void outsideScope_isAccessDenied() {
        assertThat(provider.outsideScope("machines")).isInstanceOf(AccessDeniedException.class);
    }
}
