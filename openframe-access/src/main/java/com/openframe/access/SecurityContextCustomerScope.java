package com.openframe.access;

import com.openframe.data.mongo.CustomerScopeProvider;
import com.openframe.security.access.Access;
import com.openframe.security.access.HasAccess;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;
import java.util.Set;

/**
 * The customers of the request's resolved access, for the Mongo customer filter (design doc #55, section 5). Only a
 * person, Mingo acting for a person, or an API key is limited, and only when the role's scope names customers; a
 * device, Fae, a system job and work with no authentication at all (Kafka consumers, schedulers) run unfiltered.
 */
public class SecurityContextCustomerScope implements CustomerScopeProvider {

    @Override
    public Optional<Set<String>> restriction() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof HasAccess hasAccess)) {
            return Optional.empty();
        }
        return restrictionOf(hasAccess.getAccess());
    }

    /** The customers {@code access} is limited to; empty for every customer or a principal without a role. */
    static Optional<Set<String>> restrictionOf(Access access) {
        if (!(access instanceof Access.WithRole withRole) || withRole.scope().all()) {
            return Optional.empty();
        }
        return Optional.of(withRole.scope().organizationIds());
    }

    @Override
    public RuntimeException outsideScope(String collection) {
        return new AccessDeniedException("The record belongs to a customer outside your access");
    }
}
