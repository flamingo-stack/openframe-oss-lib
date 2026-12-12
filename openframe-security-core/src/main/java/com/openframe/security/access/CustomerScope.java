package com.openframe.security.access;

import java.io.Serial;
import java.io.Serializable;
import java.util.Set;

/**
 * The customers a person, key or Mingo call may touch: all of them, or a named list (empty = none yet).
 * Customers are organizations, named by organization id. Immutable.
 *
 * @param all             every customer, including ones added later; Owner and Admin always
 * @param organizationIds the named customers when {@code all} is false; empty when {@code all} is true
 */
public record CustomerScope(boolean all, Set<String> organizationIds) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** The one "every customer" instance. */
    private static final CustomerScope ALL = new CustomerScope(true, Set.of());

    public CustomerScope {
        organizationIds = all ? Set.of() : Set.copyOf(organizationIds);
    }

    /** Every customer, including ones added later. */
    public static CustomerScope allCustomers() {
        return ALL;
    }

    /**
     * The named customers only; an empty set means none yet.
     *
     * @throws NullPointerException when the set or one of its ids is null
     */
    public static CustomerScope of(Set<String> organizationIds) {
        return new CustomerScope(false, organizationIds);
    }

    /** Whether a record of {@code organizationId} is inside this scope. */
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
