package com.openframe.security.access;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * A level for every {@link Area}, as a role sets them; an area not named is {@link Level#NONE}. Immutable.
 */
public final class AccessLevels implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** The one "nothing anywhere" instance. */
    private static final AccessLevels NONE = new AccessLevels(new EnumMap<>(Area.class));

    /** The areas above {@code NONE}; unmodifiable. */
    private final Map<Area, Level> levels;

    private AccessLevels(EnumMap<Area, Level> levels) {
        this.levels = Collections.unmodifiableMap(levels);
    }

    /**
     * Levels from a map, as a stored role holds them.
     *
     * @throws IllegalArgumentException when a level is one the area does not have (View on Unattended access,
     *                                  Manage on Audit log)
     * @throws NullPointerException     when an area or a level is null, e.g. a stored role with a missing value
     */
    public static AccessLevels of(Map<Area, Level> levels) {
        EnumMap<Area, Level> copy = new EnumMap<>(Area.class);
        for (Map.Entry<Area, Level> entry : levels.entrySet()) {
            Area area = Objects.requireNonNull(entry.getKey(), "area");
            Level level = Objects.requireNonNull(entry.getValue(), () -> "level of " + area);
            if (!area.canSet(level)) {
                throw new IllegalArgumentException(area + " has no " + level + " level");
            }
            if (level != Level.NONE) {
                copy.put(area, level);
            }
        }
        return new AccessLevels(copy);
    }

    /** Every area at {@link Level#NONE}. */
    public static AccessLevels none() {
        return NONE;
    }

    /** Every area at its {@link Area#highestLevel() highest level}: Owner and Admin (View on Audit log). */
    public static AccessLevels highest() {
        EnumMap<Area, Level> all = new EnumMap<>(Area.class);
        for (Area area : Area.values()) {
            all.put(area, area.highestLevel());
        }
        return new AccessLevels(all);
    }

    /**
     * Re-validates on deserialization, so a tampered or outdated session cannot carry a null or a level an area
     * does not have. A level the area no longer has is lowered to the {@link Area#atMost highest one it has below}
     * instead of failing: a session from before Audit log lost Manage reads as View there, never wider.
     */
    @Serial
    private Object readResolve() {
        EnumMap<Area, Level> fitted = new EnumMap<>(Area.class);
        for (Map.Entry<Area, Level> entry : levels.entrySet()) {
            Area area = Objects.requireNonNull(entry.getKey(), "area");
            Level level = Objects.requireNonNull(entry.getValue(), () -> "level of " + area);
            fitted.put(area, area.atMost(level));
        }
        return of(fitted);
    }

    /** The level set on {@code area}; {@code NONE} when the role does not name it. */
    public Level level(Area area) {
        return levels.getOrDefault(area, Level.NONE);
    }

    /** Whether {@code area} is at {@code level} or above. */
    public boolean has(Area area, Level level) {
        return level(area).isAtLeast(level);
    }

    /**
     * A copy with one area changed.
     */
    public AccessLevels with(Area area, Level level) {
        EnumMap<Area, Level> copy = new EnumMap<>(Area.class);
        copy.putAll(levels);
        copy.put(area, level);
        return of(copy);
    }

    /** The areas above {@code NONE} and their levels. */
    public Map<Area, Level> asMap() {
        return levels;
    }

    /**
     * The authorities these levels grant: one per area, the level the role sets. {@code MANAGE} does not add
     * {@code VIEW} here; {@link AccessRoleHierarchy} does that wherever authorities are checked.
     */
    public Set<String> permissions() {
        Set<String> permissions = new LinkedHashSet<>();
        levels.forEach((area, level) -> permissions.add(area.permission(level)));
        return permissions;
    }

    /**
     * Whether every level here is at or below the same area's level in {@code other}: the grant rule "you may
     * give a role only if every level in it is at or below yours".
     */
    public boolean isWithin(AccessLevels other) {
        for (Map.Entry<Area, Level> entry : levels.entrySet()) {
            if (!other.has(entry.getKey(), entry.getValue())) {
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof AccessLevels other && levels.equals(other.levels);
    }

    @Override
    public int hashCode() {
        return levels.hashCode();
    }

    @Override
    public String toString() {
        return levels.toString();
    }
}
