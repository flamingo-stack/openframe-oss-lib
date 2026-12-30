package com.openframe.api.dto.access;

import com.openframe.security.access.Area;
import com.openframe.security.access.Level;

import java.util.List;

/**
 * The permission catalogue for the role editor, generated from the code: the areas in their groups and order,
 * the levels each allows, and the dependencies between levels.
 *
 * @param groups       the editor sections, in order
 * @param dependencies the levels that need another level
 * @param permissions  every permission a check may require, in catalogue order (the {@code AccessPermission} values)
 */
public record AccessCatalogueView(List<Group> groups, List<Dependency> dependencies, List<String> permissions) {

    /**
     * One editor section.
     *
     * @param group the section
     * @param areas its areas, in order
     */
    public record Group(Area.Group group, List<AreaEntry> areas) {
    }

    /**
     * One area.
     *
     * @param area           the area
     * @param order          its position across all areas, from 0
     * @param levels         the levels a role may set on it, lowest first
     * @param hiddenInEditor kept in the catalogue but not shown in the editor yet (none today)
     */
    public record AreaEntry(Area area, int order, List<Level> levels, boolean hiddenInEditor) {
    }

    /**
     * {@code area} at {@code level} or above needs {@code requiredArea} at {@code requiredLevel} or above.
     */
    public record Dependency(Area area, Level level, Area requiredArea, Level requiredLevel) {
    }
}
