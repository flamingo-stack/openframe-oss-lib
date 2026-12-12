package com.openframe.security.access;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

import static com.openframe.security.access.Area.*;
import static com.openframe.security.access.Level.MANAGE;
import static com.openframe.security.access.Level.VIEW;

/**
 * The four roles every tenant has (design doc #55, "Built-in roles").
 *
 * <p>Owner and Admin are locked and never stored: every area at Manage, and the Owner alone also holds
 * {@link Permissions#OWNERSHIP_TRANSFER}. Technician and Read-only are editable: these levels are their templates, used
 * until a tenant edits them and for any area a stored copy has never seen. A custom role copies its levels
 * from one of them, or from nothing, when it is created.
 */
@Getter
@RequiredArgsConstructor
public enum BuiltInRole {

    OWNER("OWNER", true, AccessLevels.allManage()),
    ADMIN("ADMIN", true, AccessLevels.allManage()),
    TECHNICIAN("TECHNICIAN", false, technicianLevels()),
    READ_ONLY("READ_ONLY", false, readOnlyLevels());

    /**
     * The role id stored in a person's access, e.g. {@code TECHNICIAN}. Upper case, so it never collides with a
     * custom role's id (a Mongo ObjectId, lower-case hex).
     */
    private final String id;

    /** Owner and Admin: their levels cannot be edited and they are never stored in the roles collection. */
    private final boolean locked;

    /** The levels in code: final for a locked role, the template for an editable one. */
    private final AccessLevels templateLevels;

    /** The built-in role with this id, or empty for a custom role id or null. Case-sensitive. */
    public static Optional<BuiltInRole> byId(String id) {
        for (BuiltInRole role : values()) {
            if (role.id.equals(id)) {
                return Optional.of(role);
            }
        }
        return Optional.empty();
    }

    /**
     * Manage on the day-to-day work, View on company data and API keys (the brief: View lists one's own keys),
     * nothing on time approval, the audit log and billing.
     */
    private static AccessLevels technicianLevels() {
        Map<Area, Level> levels = new EnumMap<>(Area.class);
        for (Area area : new Area[] {DEVICES, REMOTE_SESSIONS, UNATTENDED_ACCESS, SOFTWARE, INCIDENTS,
                SCRIPT_LIBRARY, SCRIPT_RUNS, MONITORING, TICKETS, TIME_ENTRIES, KNOWLEDGE_BASE, MINGO}) {
            levels.put(area, MANAGE);
        }
        for (Area area : new Area[] {CUSTOMERS, CLOUD_TENANTS, USERS_AND_ROLES, API_KEYS, SETTINGS}) {
            levels.put(area, VIEW);
        }
        return AccessLevels.of(levels);
    }

    /**
     * View everywhere, the audit log included; nothing on unattended access, time approval, API keys and
     * billing.
     */
    private static AccessLevels readOnlyLevels() {
        Map<Area, Level> levels = new EnumMap<>(Area.class);
        for (Area area : Area.values()) {
            if (area.allows(VIEW)) {
                levels.put(area, VIEW);
            }
        }
        levels.remove(API_KEYS);
        levels.remove(BILLING);
        return AccessLevels.of(levels);
    }
}
