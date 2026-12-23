package com.openframe.access;

import com.openframe.core.access.SystemJob;
import com.openframe.security.access.Access;
import com.openframe.security.access.CallerCustomers;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
    @DisplayName("Given a ready application, when a thread with no caller and no system-job mark touches a scoped collection, then it fails closed")
    void ready_missingCaller_failsClosed() {
        SecurityContextCustomerScope ready = new SecurityContextCustomerScope();
        ready.markReady();

        assertThatThrownBy(ready::restriction).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no caller");
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("x", "y"));
        assertThatThrownBy(ready::restriction).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("Given a ready application, when a declared system job with no caller touches a scoped collection, then it runs unfiltered")
    void ready_systemJob_runsUnfiltered() {
        SecurityContextCustomerScope ready = new SecurityContextCustomerScope();
        ready.markReady();

        assertThat(SystemJob.call(() -> ready.restriction())).isEmpty();
        assertThat(CallerCustomers.asSystem(() -> ready.restriction())).isEmpty();
        assertThat(SystemJob.isRunning()).isFalse();
    }

    @Test
    @DisplayName("Given a ready application, when a person limited to A calls, then the backstop does not fire and A is the scope; inside a system job it is lifted")
    void ready_withCaller_isRestricted() {
        SecurityContextCustomerScope ready = new SecurityContextCustomerScope();
        ready.markReady();
        signIn(technician(PrincipalType.STAFF, CustomerScope.of(Set.of("org-a"))));

        assertThat(ready.restriction()).contains(Set.of("org-a"));
        assertThat(CallerCustomers.asSystem(() -> ready.restriction())).isEmpty();
        assertThat(ready.restriction()).contains(Set.of("org-a"));
    }

    @Test
    @DisplayName("Given a ready application, when a thread with no caller touches a named collection, then the refusal names it")
    void ready_missingCaller_namesTheCollection() {
        SecurityContextCustomerScope ready = new SecurityContextCustomerScope();
        ready.markReady();

        assertThatThrownBy(() -> ready.restriction("machines")).hasMessageContaining("collection machines");
    }

    @Test
    @DisplayName("Given a log-only hit, when its code path is described, then it names the application frames that called the filter")
    void callingCode_namesTheApplicationFrames() {
        String calling = SecurityContextCustomerScope.callingCode();

        assertThat(calling).contains(SecurityContextCustomerScopeTest.class.getName() + ".callingCode_namesTheApplicationFrames:");
        assertThat(calling).doesNotContain("org.junit").doesNotContain(SecurityContextCustomerScope.class.getName() + ".");
    }

    @Test
    @DisplayName("Given the log setting, when a thread with no caller touches a scoped collection, then it runs unfiltered as before")
    void ready_missingCaller_logOnly() {
        SecurityContextCustomerScope logging =
                new SecurityContextCustomerScope(SecurityContextCustomerScope.MissingCaller.LOG);
        logging.markReady();

        assertThat(logging.restriction()).isEmpty();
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
