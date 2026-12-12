package com.openframe.security.access;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Levels that need another level: a role that can run scripts on devices it cannot see is never produced
 * (design doc #55, "Dependency"). The role editor raises and lowers through these as you click; here only
 * the check ({@link #unmet}) and the raise ({@link #raiseRequired}) the service needs.
 */
public final class LevelDependencies {

    /**
     * {@code area} at {@code level} or above needs {@code requiredArea} at {@code requiredLevel} or above.
     */
    public record Dependency(Area area, Level level, Area requiredArea, Level requiredLevel) {

        /** Whether {@code levels} sets the dependent area high enough for this rule to apply. */
        boolean appliesTo(AccessLevels levels) {
            return levels.has(area, level);
        }

        /** Whether {@code levels} holds the required area at the required level. */
        boolean isMetBy(AccessLevels levels) {
            return levels.has(requiredArea, requiredLevel);
        }
    }

    /** Every dependency, from design doc #55 ("Dependency"). */
    public static final List<Dependency> ALL = List.of(
            new Dependency(Area.SCRIPT_RUNS, Level.MANAGE, Area.DEVICES, Level.VIEW),
            new Dependency(Area.SOFTWARE, Level.MANAGE, Area.DEVICES, Level.VIEW),
            new Dependency(Area.MONITORING, Level.MANAGE, Area.DEVICES, Level.VIEW),
            new Dependency(Area.REMOTE_SESSIONS, Level.VIEW, Area.DEVICES, Level.VIEW),
            new Dependency(Area.UNATTENDED_ACCESS, Level.MANAGE, Area.REMOTE_SESSIONS, Level.MANAGE),
            new Dependency(Area.TIME_APPROVAL, Level.MANAGE, Area.TIME_ENTRIES, Level.VIEW),
            new Dependency(Area.CLOUD_TENANTS, Level.MANAGE, Area.CUSTOMERS, Level.VIEW));

    private LevelDependencies() {
    }

    /**
     * The dependencies {@code levels} breaks; empty for a valid role.
     */
    public static List<Dependency> unmet(AccessLevels levels) {
        List<Dependency> unmet = new ArrayList<>();
        for (Dependency dependency : ALL) {
            if (dependency.appliesTo(levels) && !dependency.isMetBy(levels)) {
                unmet.add(dependency);
            }
        }
        return unmet;
    }

    /**
     * {@code levels} with every required level raised until nothing is unmet, as the editor does when a level
     * is raised. Repeats because a raise can itself need another (Unattended access → Remote sessions →
     * Devices).
     */
    public static AccessLevels raiseRequired(AccessLevels levels) {
        AccessLevels current = levels;
        List<Dependency> unmet = unmet(current);
        while (!unmet.isEmpty()) {
            Map<Area, Level> raised = new EnumMap<>(Area.class);
            raised.putAll(current.asMap());
            for (Dependency dependency : unmet) {
                raised.merge(dependency.requiredArea(), dependency.requiredLevel(), Level::max);
            }
            current = AccessLevels.of(raised);
            unmet = unmet(current);
        }
        return current;
    }
}
