package com.openframe.security.access;

import java.util.Set;

/**
 * The customers a person, key or Mingo call may touch: all of them, or a named list (empty = none yet).
 * Customers are organizations, named by organization id.
 *
 * @param all             every customer, including ones added later; Owner and Admin always
 * @param organizationIds the named customers when {@code all} is false
 */
public record CustomerScope(boolean all, Set<String> organizationIds) {

    private static final CustomerScope ALL = new CustomerScope(true, Set.of());

    public CustomerScope {
        organizationIds = all ? Set.of() : Set.copyOf(organizationIds);
    }

    public static CustomerScope allCustomers() {
        return ALL;
    }

    public static CustomerScope of(Set<String> organizationIds) {
        return new CustomerScope(false, organizationIds);
    }

    public boolean includes(String organizationId) {
        return all || organizationIds.contains(organizationId);
    }

    /**
     * Whether this scope is inside {@code other}: the grant rule "customers only from your own".
     */
    public boolean isWithin(CustomerScope other) {
        if (other.all) {
            return true;
        }
        return !all && other.organizationIds.containsAll(organizationIds);
    }
}
