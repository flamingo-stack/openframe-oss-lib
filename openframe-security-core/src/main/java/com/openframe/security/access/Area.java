package com.openframe.security.access;

import java.util.EnumSet;
import java.util.Set;

/**
 * The parts of the product a role sets a {@link Level} on. The list follows the product's navigation
 * (design doc #55, "Areas"). Dashboard and Logs have no area: they show what the person's other levels and
 * customers allow.
 *
 * <p>Each area's authorities are {@code <NAME>_VIEW} and {@code <NAME>_MANAGE}, listed as constants in
 * {@link Permissions}. Unattended access has no View level. Time approval was dropped from the catalogue (PM,
 * design doc #55, comment #204): 19 areas.
 */
public enum Area {

    DEVICES(Group.DEVICES_AND_REMOTE),
    /** View lists sessions and plays recordings; joining or watching a live session needs Manage (PM, #188). */
    REMOTE_SESSIONS(Group.DEVICES_AND_REMOTE),
    UNATTENDED_ACCESS(Group.DEVICES_AND_REMOTE, false),
    SOFTWARE(Group.DEVICES_AND_REMOTE),
    INCIDENTS(Group.DEVICES_AND_REMOTE),

    SCRIPT_LIBRARY(Group.AUTOMATION),
    SCRIPT_RUNS(Group.AUTOMATION),
    MONITORING(Group.AUTOMATION),

    TICKETS(Group.SERVICE_DESK),
    TIME_ENTRIES(Group.SERVICE_DESK),
    KNOWLEDGE_BASE(Group.SERVICE_DESK),

    CUSTOMERS(Group.COMPANY),
    CLOUD_TENANTS(Group.COMPANY),
    USERS_AND_ROLES(Group.COMPANY),
    API_KEYS(Group.COMPANY),
    SETTINGS(Group.COMPANY),
    AUDIT_LOG(Group.COMPANY),
    BILLING(Group.COMPANY),

    MINGO(Group.MINGO);

    /**
     * The section of the role editor an area is shown under.
     */
    public enum Group {
        DEVICES_AND_REMOTE,
        AUTOMATION,
        SERVICE_DESK,
        COMPANY,
        MINGO
    }

    /** The editor section this area is shown under. */
    private final Group group;

    /** False for an all-or-nothing area (Unattended access): no View level. */
    private final boolean hasView;

    /** An area with all three levels. */
    Area(Group group) {
        this(group, true);
    }

    /** An area that may lack a View level. */
    Area(Group group, boolean hasView) {
        this.group = group;
        this.hasView = hasView;
    }

    /** The editor section this area is shown under. */
    public Group group() {
        return group;
    }

    /**
     * The levels a role may set on this area: {@code NONE} and {@code MANAGE} always, {@code VIEW} unless the
     * area is all-or-nothing.
     */
    public Set<Level> allowedLevels() {
        return hasView ? EnumSet.allOf(Level.class) : EnumSet.of(Level.NONE, Level.MANAGE);
    }

    /** Whether a role may set {@code level} on this area. */
    public boolean allows(Level level) {
        return level == Level.NONE || level == Level.MANAGE || hasView;
    }

    /**
     * The authority a role at {@code level} on this area holds, e.g. {@code DEVICES_MANAGE}.
     *
     * @throws IllegalArgumentException for {@code NONE} or a level the area does not have
     */
    public String permission(Level level) {
        if (level == Level.NONE || !allows(level)) {
            throw new IllegalArgumentException(name() + " has no " + level + " permission");
        }
        return name() + "_" + level.name();
    }
}
