package com.openframe.api.security;

import com.openframe.data.repository.knowledgebase.KnowledgeBaseItemRepository;
import com.openframe.data.repository.ticket.TicketRepository;
import com.openframe.graphql.relay.NodeType;
import com.openframe.security.access.CallerCustomers;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * The type an assignable item is stored as. Assignments are keyed by the item's raw id, so the type a client names in
 * the Relay id must be the stored one, or a caller with one area could reach another area's item by relabelling it.
 */
@Component
public class StoredAssignableItems {

    private final List<AssignableItemLookup> lookups;

    public StoredAssignableItems(TicketRepository tickets, KnowledgeBaseItemRepository articles,
                                 ObjectProvider<AssignableItemLookup> otherLookups) {
        List<AssignableItemLookup> all = new ArrayList<>();
        all.add(lookup(NodeType.TICKET, tickets::existsById));
        all.add(lookup(NodeType.KNOWLEDGE_BASE_ITEM, articles::existsById));
        otherLookups.orderedStream().forEach(all::add);
        this.lookups = List.copyOf(all);
    }

    /**
     * The type {@code rawId} is stored as among the known assignable types; empty when none of them has it. Read
     * across every customer, so an item the customer filter hides still has its type.
     */
    public Optional<NodeType> typeOf(String rawId) {
        return CallerCustomers.asSystem(() -> lookups.stream()
                .filter(lookup -> lookup.exists(rawId))
                .map(AssignableItemLookup::type)
                .findFirst());
    }

    /** Whether the caller can see the item {@code rawId}: the lookups read through the customer filter. */
    public boolean isVisible(String rawId) {
        return lookups.stream().anyMatch(lookup -> lookup.exists(rawId));
    }

    private static AssignableItemLookup lookup(NodeType type, Predicate<String> exists) {
        return new AssignableItemLookup() {
            @Override
            public NodeType type() {
                return type;
            }

            @Override
            public boolean exists(String rawId) {
                return exists.test(rawId);
            }
        };
    }
}
