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
 * The four roles every tenant has: Owner and Admin locked at every area's highest level (Manage, View on the
 * audit log), Technician and Read-only editable templates (design doc #55).
 */
@Getter
@RequiredArgsConstructor
public enum BuiltInRole {

    OWNER("OWNER", true, AccessLevels.highest()),
    ADMIN("ADMIN", true, AccessLevels.highest()),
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
     * nothing on the audit log and billing.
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
     * View everywhere, the audit log included; nothing on unattended access, API keys and billing.
     */
    private static AccessLevels readOnlyLevels() {
        Map<Area, Level> levels = new EnumMap<>(Area.class);
        for (Area area : Area.values()) {
            if (area.canSet(VIEW)) {
                levels.put(area, VIEW);
            }
        }
        levels.remove(API_KEYS);
        levels.remove(BILLING);
        return AccessLevels.of(levels);
    }
}
