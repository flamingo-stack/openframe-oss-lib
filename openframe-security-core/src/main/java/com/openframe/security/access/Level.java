package com.openframe.security.access;

/**
 * How much a role may do on one {@link Area}. Ordered: {@code NONE < VIEW < MANAGE}, so a level
 * covers every level below it.
 */
public enum Level {

    /** Nothing on the area: its pages are empty and its operations are refused. */
    NONE,

    /** Read what the area holds, within the person's customers. */
    VIEW,

    /** Read and change what the area holds, within the person's customers. */
    MANAGE;

    /**
     * Whether this level covers {@code other}: {@code MANAGE} covers {@code VIEW} and {@code NONE}.
     */
    public boolean covers(Level other) {
        return compareTo(other) >= 0;
    }

    /**
     * The higher of two levels.
     */
    public static Level max(Level a, Level b) {
        return a.covers(b) ? a : b;
    }
}
