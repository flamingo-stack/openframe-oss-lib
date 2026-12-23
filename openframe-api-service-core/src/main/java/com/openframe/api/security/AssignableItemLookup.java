package com.openframe.api.security;

import com.openframe.graphql.relay.NodeType;

/**
 * Tells whether a raw id is a stored item of one assignable type (a ticket, an article, an insight), so an
 * assignment operation can check the type a client put in the Relay id against the stored item. This library
 * provides tickets and knowledge base articles; a service with other assignable items adds a bean for each.
 */
public interface AssignableItemLookup {

    /** The node type of the items this lookup knows. */
    NodeType type();

    /** Whether {@code rawId} is a stored item of {@link #type()} in this tenant. */
    boolean exists(String rawId);
}
