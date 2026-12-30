package com.openframe.security.access;

import com.openframe.security.authentication.AuthPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CallerCustomersTest {

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static void signIn(Access access) {
        AuthPrincipal principal = AuthPrincipal.builder().id("user-1").roles(List.of()).build();
        SecurityContextHolder.getContext().setAuthentication(new AccessAuthentication(principal, null, access));
    }

    private static void signInScopedTo(String... organizationIds) {
        signIn(new Access.WithRole(PrincipalType.STAFF, BuiltInRole.TECHNICIAN.getId(),
                BuiltInRole.TECHNICIAN.getTemplateLevels(), CustomerScope.of(Set.of(organizationIds))));
    }

    @Test
    @DisplayName("Given no limited caller, when a filter is narrowed, then it is returned unchanged")
    void unrestricted_keepsTheFilter() {
        assertThat(CallerCustomers.narrow(List.of())).isEmpty();
        assertThat(CallerCustomers.narrow(null)).isNull();

        signIn(Access.staff(BuiltInRole.ADMIN));
        assertThat(CallerCustomers.narrow(List.of("org-b"))).containsExactly("org-b");
    }

    @Test
    @DisplayName("Given a caller limited to A and B, when no customer is asked for, then the filter is A and B")
    void restricted_emptyFilterBecomesTheScope() {
        signInScopedTo("org-a", "org-b");

        assertThat(CallerCustomers.narrow(List.of())).containsExactly("org-a", "org-b");
        assertThat(CallerCustomers.narrow(null)).containsExactly("org-a", "org-b");
    }

    @Test
    @DisplayName("Given a caller limited to A, when A and C are asked for, then only A is kept")
    void restricted_keepsOnlyCustomersInside() {
        signInScopedTo("org-a");

        assertThat(CallerCustomers.narrow(List.of("org-a", "org-c"))).containsExactly("org-a");
    }

    @Test
    @DisplayName("Given a caller limited to A, when only C is asked for, then the filter matches no customer")
    void restricted_nothingLeftMatchesNothing() {
        signInScopedTo("org-a");

        assertThat(CallerCustomers.narrow(List.of("org-c"))).containsExactly(CallerCustomers.NO_CUSTOMER);
    }

    @Test
    @DisplayName("Given a caller with no customer at all, when a filter is narrowed, then it matches no customer")
    void restrictedToNothing_matchesNothing() {
        signInScopedTo();

        assertThat(CallerCustomers.narrow(List.of())).containsExactly(CallerCustomers.NO_CUSTOMER);
    }

    @Test
    @DisplayName("Given a limited caller, when the person is asked, then it is their user id; a caller with every customer gets none")
    void personId_onlyForLimitedCallers() {
        signInScopedTo("org-a");
        assertThat(CallerCustomers.personId()).contains("user-1");

        signIn(Access.staff(BuiltInRole.ADMIN));
        assertThat(CallerCustomers.personId()).isEmpty();

        SecurityContextHolder.clearContext();
        assertThat(CallerCustomers.personId()).isEmpty();
    }

    @Test
    @DisplayName("Given a caller limited to A, when a new customer C is allowed for one write, then C is inside only during it (decision 7)")
    void allowing_addsTheNewCustomerForOneWriteOnly() {
        signInScopedTo("org-a");

        Set<String> during = CallerCustomers.allowing("org-c", () -> CallerCustomers.restriction().orElseThrow());

        assertThat(during).containsExactlyInAnyOrder("org-a", "org-c");
        assertThat(CallerCustomers.restriction()).contains(Set.of("org-a"));
    }

    @Test
    @DisplayName("Given a person limited to A, when work runs as a system job, then it is not limited inside and limited again after")
    void asSystem_liftsTheLimitOnlyInside() {
        signInScopedTo("org-a");

        assertThat(CallerCustomers.asSystem(CallerCustomers::restriction)).isEmpty();
        assertThat(CallerCustomers.asSystem(() -> CallerCustomers.narrow(List.of("org-b")))).containsExactly("org-b");
        assertThat(CallerCustomers.restriction()).contains(java.util.Set.of("org-a"));
        assertThat(CallerCustomers.hasCaller()).isTrue();
    }

    @Test
    @DisplayName("Given a person limited to A, when a tenant-wide setting is changed, then it is refused naming no permission")
    void requireEveryCustomer_limitedCaller_refused() {
        signInScopedTo("org-a");

        assertThatThrownBy(CallerCustomers::requireEveryCustomer).isExactlyInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("Given a caller with every customer, no caller or a system job, when a tenant-wide setting is changed, then it goes on")
    void requireEveryCustomer_notLimited_allowed() {
        assertThatCode(CallerCustomers::requireEveryCustomer).doesNotThrowAnyException();

        signIn(Access.staff(BuiltInRole.ADMIN));
        assertThatCode(CallerCustomers::requireEveryCustomer).doesNotThrowAnyException();

        signInScopedTo("org-a");
        assertThatCode(() -> CallerCustomers.asSystem(CallerCustomers::requireEveryCustomer))
                .doesNotThrowAnyException();
    }
}
