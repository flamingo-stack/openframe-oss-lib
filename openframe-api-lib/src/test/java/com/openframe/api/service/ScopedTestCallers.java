package com.openframe.api.service;

import com.openframe.security.access.Access;
import com.openframe.security.access.AccessAuthentication;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.authentication.AuthPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Set;

/** Signs a technician limited to some customers into the current thread, for the customer-scope tests. */
public final class ScopedTestCallers {

    private ScopedTestCallers() {
    }

    /** Signs in a technician limited to {@code organizationIds}; clear the context after the test. */
    public static void signInScopedTo(String... organizationIds) {
        AuthPrincipal principal = AuthPrincipal.builder().id("tech-a").roles(List.of()).build();
        Access access = new Access.WithRole(PrincipalType.STAFF, BuiltInRole.TECHNICIAN.getId(),
                BuiltInRole.TECHNICIAN.getTemplateLevels(), CustomerScope.of(Set.of(organizationIds)));
        SecurityContextHolder.getContext().setAuthentication(new AccessAuthentication(principal, null, access));
    }
}
