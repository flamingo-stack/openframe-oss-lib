package com.openframe.api.security;

import com.openframe.graphql.relay.NodeType;
import com.openframe.security.access.Area;
import lombok.experimental.UtilityClass;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

import static com.openframe.security.access.Area.AUDIT_LOG;
import static com.openframe.security.access.Area.CUSTOMERS;
import static com.openframe.security.access.Area.DEVICES;
import static com.openframe.security.access.Area.INCIDENTS;
import static com.openframe.security.access.Area.KNOWLEDGE_BASE;
import static com.openframe.security.access.Area.MINGO;
import static com.openframe.security.access.Area.SCRIPT_LIBRARY;
import static com.openframe.security.access.Area.SCRIPT_RUNS;
import static com.openframe.security.access.Area.SETTINGS;
import static com.openframe.security.access.Area.SOFTWARE;
import static com.openframe.security.access.Area.TICKETS;
import static com.openframe.security.access.Area.TIME_ENTRIES;

/**
 * The catalogue area each Relay node type belongs to. A type without an area (a tag, a notification, an assignment,
 * a log event: Dashboard and Logs have no level) is open to any staff member. A user needs Users and roles View, as
 * every other read of a person does.
 */
@UtilityClass
class NodeAreas {

    private static final Map<NodeType, Area> AREAS = areas();

    /** The area {@code type} belongs to; empty for a type any staff member may read. */
    static Optional<Area> of(NodeType type) {
        return Optional.ofNullable(AREAS.get(type));
    }

    /** The area of each node type that has one. */
    private static Map<NodeType, Area> areas() {
        Map<NodeType, Area> areas = new EnumMap<>(NodeType.class);
        put(areas, DEVICES, NodeType.MACHINE, NodeType.MACHINE_TAG, NodeType.TOOL_CONNECTION,
                NodeType.INSTALLED_AGENT);
        put(areas, CUSTOMERS, NodeType.ORGANIZATION);
        put(areas, SETTINGS, NodeType.INTEGRATED_TOOL, NodeType.TENANT);
        put(areas, MINGO, NodeType.DIALOG, NodeType.MESSAGE, NodeType.GUARDRAIL_POLICY, NodeType.MINGO_MEMORY_ENTRY,
                NodeType.MINGO_MEMORY_REVISION, NodeType.TOOL_APPROVAL_RULE);
        put(areas, AUDIT_LOG, NodeType.AUDIT_EVENT, NodeType.AUDIT_EVENT_DETAILS);
        put(areas, SCRIPT_LIBRARY, NodeType.SCRIPT);
        put(areas, SCRIPT_RUNS, NodeType.SCRIPT_EXECUTION, NodeType.SCRIPT_SCHEDULE, NodeType.SCHEDULE_RUN);
        put(areas, SOFTWARE, NodeType.SOFTWARE_BUNDLE, NodeType.SOFTWARE_SCHEDULE);
        put(areas, TICKETS, NodeType.TICKET, NodeType.TICKET_NOTE, NodeType.TICKET_ATTACHMENT,
                NodeType.TICKET_STATUS_DEFINITION, NodeType.MAILBOX, NodeType.HELD_EMAIL,
                NodeType.EMAIL_BLOCK_LIST_ENTRY);
        put(areas, Area.USERS_AND_ROLES, NodeType.USER, NodeType.INVITATION);
        put(areas, KNOWLEDGE_BASE, NodeType.KNOWLEDGE_BASE_ITEM);
        put(areas, INCIDENTS, NodeType.INSIGHT, NodeType.INSIGHT_GROUP);
        put(areas, TIME_ENTRIES, NodeType.TIME_ENTRY);
        return Collections.unmodifiableMap(areas);
    }

    /** Maps every one of {@code types} to {@code area}. */
    private static void put(Map<NodeType, Area> areas, Area area, NodeType... types) {
        for (NodeType type : types) {
            areas.put(type, area);
        }
    }
}
