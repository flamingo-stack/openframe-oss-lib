package com.openframe.api.security;

import com.openframe.graphql.relay.NodeType;
import com.openframe.graphql.relay.ParsedRelayId;
import com.openframe.graphql.relay.RelayIdCodec;
import com.openframe.security.access.AccessCheck;
import com.openframe.security.access.CallerCustomers;
import com.openframe.security.access.Area;
import com.openframe.security.access.Level;
import com.openframe.security.access.PrincipalType;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Per-type access for operations that take a Relay id of several types: {@code node}, {@code nodes} and the item
 * assignments. The permission is the area of the id's type ({@link NodeAreas}), at View to read and Manage to
 * change.
 */
@Component("nodeAccess")
@RequiredArgsConstructor
public class NodeAccess {

    /** The item types an assignment hangs on; a raw id of unknown type needs the level on all of their areas. */
    private static final Set<NodeType> ASSIGNABLE_ITEM_TYPES =
            EnumSet.of(NodeType.TICKET, NodeType.KNOWLEDGE_BASE_ITEM, NodeType.INSIGHT, NodeType.INSIGHT_GROUP);

    /** The areas of those item types. */
    private static final Set<Area> ASSIGNABLE_ITEM_AREAS =
            EnumSet.of(Area.TICKETS, Area.KNOWLEDGE_BASE, Area.INCIDENTS);

    private final RelayIdCodec relayIdCodec;
    private final AccessCheck accessCheck;
    private final StoredAssignableItems storedItems;

    /**
     * Whether the caller may read the node {@code globalId}: View on its type's area, or any staff member for a type
     * without an area or an id that is not a Relay id (the finder answers null for it).
     */
    public boolean canView(String globalId, Authentication authentication) {
        return areaOf(globalId)
                .map(area -> holds(authentication, area, Level.VIEW))
                .orElseGet(() -> isStaff(authentication));
    }

    /** Whether the caller may read every node in {@code globalIds}. */
    public boolean canViewAll(List<String> globalIds, Authentication authentication) {
        if (globalIds == null) {
            return isStaff(authentication);
        }
        return globalIds.stream().allMatch(id -> canView(id, authentication));
    }

    /** Whether the caller may read the assignments of the item {@code itemId} (a ticket, article or insight). */
    public boolean canViewItem(String itemId, Authentication authentication) {
        return holdsForItem(itemId, authentication, Level.VIEW);
    }

    /** Whether the caller may change the assignments of the item {@code itemId}. */
    public boolean canManageItem(String itemId, Authentication authentication) {
        return holdsForItem(itemId, authentication, Level.MANAGE);
    }

    /**
     * The level on the area of the type the item is stored as. Assignments are keyed by the raw id, so a Relay id whose
     * type is not the stored one (a knowledge base article labelled as a ticket) is refused, and so is an item a person
     * limited to some customers cannot see. When the stored type is not known (a raw id, a type no assignment hangs on,
     * or a raw id no registered lookup recognises, such as an insight where the insight lookup is absent) the level is
     * needed on every assignable area: the check fails closed.
     */
    private boolean holdsForItem(String itemId, Authentication authentication, Level level) {
        Optional<ParsedRelayId> parsed = relayIdCodec.parse(itemId);
        Optional<NodeType> claimed = parsed.flatMap(NodeAccess::typeOf).filter(ASSIGNABLE_ITEM_TYPES::contains);
        Optional<NodeType> stored = claimed.flatMap(type -> storedItems.typeOf(parsed.get().getRawId()));
        if (stored.isEmpty()) {
            // nothing to check the customer on either, so a person limited to some customers is refused too
            return CallerCustomers.restriction().isEmpty()
                    && ASSIGNABLE_ITEM_AREAS.stream().allMatch(area -> holds(authentication, area, level));
        }
        if (stored.get() != claimed.get()) {
            return false;
        }
        // assignments carry no customer: a person limited to some customers reaches only an item they can see
        if (CallerCustomers.restriction().isPresent() && !storedItems.isVisible(parsed.get().getRawId())) {
            return false;
        }
        return NodeAreas.of(stored.get()).map(area -> holds(authentication, area, level)).orElse(false);
    }

    /** The area of the id's type; empty for an id that is not a Relay id or a type without an area. */
    private Optional<Area> areaOf(String globalId) {
        return relayIdCodec.parse(globalId)
                .flatMap(NodeAccess::typeOf)
                .flatMap(NodeAreas::of);
    }

    /** The node type the id names, if it is one we know. */
    private static Optional<NodeType> typeOf(ParsedRelayId id) {
        return Arrays.stream(NodeType.values()).filter(id::isOfType).findFirst();
    }

    /** Whether the caller holds {@code level} on {@code area}. */
    private boolean holds(Authentication authentication, Area area, Level level) {
        return accessCheck.has(authentication, area.permission(level));
    }

    /** Whether the caller is a staff member, whatever the role. */
    private boolean isStaff(Authentication authentication) {
        return accessCheck.has(authentication, PrincipalType.STAFF.authority());
    }
}
