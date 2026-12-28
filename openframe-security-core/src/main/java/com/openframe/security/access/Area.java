package com.openframe.security.access;

import lombok.Getter;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * The parts of the product a role sets a {@link Level} on (design doc #55): 19 areas, each with
 * {@code <NAME>_VIEW} and {@code <NAME>_MANAGE}, except Unattended access, which has no View, and Audit log, which
 * has no Manage.
 */
public enum Area {

    DEVICES(Group.DEVICES_AND_REMOTE),
    /** View lists sessions and plays recordings; joining or watching a live session needs Manage (PM, #188). */
    REMOTE_SESSIONS(Group.DEVICES_AND_REMOTE),
    UNATTENDED_ACCESS(Group.DEVICES_AND_REMOTE, Level.NONE, Level.MANAGE),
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
    /** Read only: nothing in the audit trail can be changed, so the area stops at View (PM, 27 Dec). */
    AUDIT_LOG(Group.COMPANY, Level.NONE, Level.VIEW),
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

    /** The levels a role may set on this area, {@code NONE} always among them. */
    private final Set<Level> levels;

    /** An area with all three levels. */
    Area(Group group) {
        this(group, Level.values());
    }

    /** An area with only {@code levels}: Unattended access has no View, Audit log no Manage. */
    Area(Group group, Level... levels) {
        this.group = group;
        this.levels = Collections.unmodifiableSet(EnumSet.copyOf(Arrays.asList(levels)));
    }

    /** The levels a role may set on this area, lowest first: {@code NONE} always, then View and Manage it has. */
    public Set<Level> allowedLevels() {
        return EnumSet.copyOf(levels);
    }

    /** Whether a role may set {@code level} on this area. */
    public boolean canSet(Level level) {
        return levels.contains(level);
    }

    /** The highest level a role may set on this area: {@code VIEW} for Audit log, {@code MANAGE} elsewhere. */
    public Level highestLevel() {
        Level highest = Level.NONE;
        for (Level level : levels) {
            highest = Level.max(highest, level);
        }
        return highest;
    }

    /**
     * The highest level this area has at or below {@code level}: a stored Manage on Audit log reads as View, a
     * stored View on Unattended access as None.
     */
    public Level atMost(Level level) {
        Level fitting = Level.NONE;
        for (Level candidate : levels) {
            if (level.isAtLeast(candidate)) {
                fitting = Level.max(fitting, candidate);
            }
        }
        return fitting;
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
