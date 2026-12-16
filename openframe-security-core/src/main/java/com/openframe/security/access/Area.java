package com.openframe.security.access;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.EnumSet;
import java.util.Set;

/**
 * The parts of the product a role sets a {@link Level} on (design doc #55): 19 areas, each with
 * {@code <NAME>_VIEW} and {@code <NAME>_MANAGE}, except Unattended access, which has no View.
 */
@AllArgsConstructor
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
    @Getter
    private final Group group;

    /** False for an all-or-nothing area (Unattended access): no View level. */
    private final boolean hasView;

    /** An area with all three levels. */
    Area(Group group) {
        this(group, true);
    }

    /**
     * The levels a role may set on this area: {@code NONE} and {@code MANAGE} always, {@code VIEW} unless the
     * area is all-or-nothing.
     */
    public Set<Level> allowedLevels() {
        return hasView ? EnumSet.allOf(Level.class) : EnumSet.of(Level.NONE, Level.MANAGE);
    }

    /** Whether a role may set {@code level} on this area. */
    public boolean canSet(Level level) {
        return level == Level.NONE || level == Level.MANAGE || hasView;
    }

    /**
     * The authority a role at {@code level} on this area holds, e.g. {@code DEVICES_MANAGE}.
     *
     * @throws IllegalArgumentException for {@code NONE} or a level the area does not have
     */
    public String permission(Level level) {
        if (!hasPermissionAt(level)) {
            throw new IllegalArgumentException(name() + " has no " + level + " permission");
        }
        return name() + "_" + level.name();
    }

    /** Whether a role at {@code level} on this area holds an authority: a level the area has, other than None. */
    private boolean hasPermissionAt(Level level) {
        return level != Level.NONE && canSet(level);
    }
}
