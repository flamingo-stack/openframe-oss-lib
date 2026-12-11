package com.openframe.security.access;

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
 * {@link Permissions#OWNER}. Technician and Read-only are editable: these levels are their templates, used
 * until a tenant edits them and for any area a stored copy has never seen. A custom role copies its levels
 * from one of them, or from nothing, when it is created.
 */
public enum BuiltInRole {

    OWNER("owner", true, AccessLevels.allManage()),
    ADMIN("admin", true, AccessLevels.allManage()),
    TECHNICIAN("technician", false, technicianLevels()),
    READ_ONLY("read-only", false, readOnlyLevels());

    private final String id;
    private final boolean locked;
    private final AccessLevels templateLevels;

    BuiltInRole(String id, boolean locked, AccessLevels templateLevels) {
        this.id = id;
        this.locked = locked;
        this.templateLevels = templateLevels;
    }

    /** The role id stored in a person's access, e.g. {@code technician}. */
    public String id() {
        return id;
    }

    /** Owner and Admin: their levels cannot be edited and they are never stored in the roles collection. */
    public boolean isLocked() {
        return locked;
    }

    /** The levels in code: final for a locked role, the template for an editable one. */
    public AccessLevels templateLevels() {
        return templateLevels;
    }

    public static Optional<BuiltInRole> byId(String id) {
        for (BuiltInRole role : values()) {
            if (role.id.equals(id)) {
                return Optional.of(role);
            }
        }
        return Optional.empty();
    }

    /**
     * Manage on the day-to-day work, View on company data and their own API keys, nothing on time approval,
     * the audit log and billing.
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
