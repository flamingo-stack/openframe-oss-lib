package com.openframe.data.mongo;

import java.util.Optional;
import java.util.Set;

/**
 * The customers the current caller is limited to, for the customer filter of {@link TenantAwareMongoTemplate}.
 * Without a bean every query runs unfiltered, as before; the access module provides one when
 * {@code openframe.access.mode} is {@code enforce}.
 */
public interface CustomerScopeProvider {

    /** No restriction: every query runs as before. */
    CustomerScopeProvider UNRESTRICTED = new CustomerScopeProvider() {
        @Override
        public Optional<Set<String>> restriction() {
            return Optional.empty();
        }

        @Override
        public RuntimeException outsideScope(String collection) {
            return new IllegalStateException("No customer restriction is active");
        }
    };

    /**
     * The organization ids the current caller may touch; empty when the caller is not limited (every customer, a
     * device, a system job or no caller at all). A present empty set means no customer at all.
     */
    Optional<Set<String>> restriction();

    /** The error for a write of a record outside the caller's customers in {@code collection}. */
    RuntimeException outsideScope(String collection);
}
