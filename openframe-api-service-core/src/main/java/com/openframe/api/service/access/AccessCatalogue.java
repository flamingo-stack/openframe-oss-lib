package com.openframe.api.service.access;

import com.openframe.api.dto.access.AccessCatalogueView;
import com.openframe.api.dto.access.AreaLevel;
import com.openframe.security.access.AccessLevels;
import com.openframe.security.access.Area;
import com.openframe.security.access.Level;
import com.openframe.security.access.LevelDependencies;
import com.openframe.security.access.Permissions;
import lombok.experimental.UtilityClass;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Builds the role editor's catalogue from {@link Area} and {@link LevelDependencies}; nothing is stored. */
@UtilityClass
public class AccessCatalogue {

    /**
     * Areas kept in the catalogue but not shown in the editor. None today: Audit log, hidden until the audit trail
     * shipped (doc #56, decision 8), is shown at None and View since the Audit log tab works (PM, 27 Dec).
     */
    static final Set<Area> HIDDEN_IN_EDITOR = EnumSet.noneOf(Area.class);

    /** The catalogue, in the order of the {@link Area} and {@link Area.Group} constants. */
    public static AccessCatalogueView view() {
        Map<Area.Group, List<AccessCatalogueView.AreaEntry>> byGroup = new EnumMap<>(Area.Group.class);
        for (Area.Group group : Area.Group.values()) {
            byGroup.put(group, new ArrayList<>());
        }
        for (Area area : Area.values()) {
            byGroup.get(area.getGroup()).add(new AccessCatalogueView.AreaEntry(area, area.ordinal(),
                    List.copyOf(area.allowedLevels()), HIDDEN_IN_EDITOR.contains(area)));
        }
        List<AccessCatalogueView.Group> groups = byGroup.entrySet().stream()
                .map(entry -> new AccessCatalogueView.Group(entry.getKey(), List.copyOf(entry.getValue())))
                .toList();
        List<AccessCatalogueView.Dependency> dependencies = LevelDependencies.ALL.stream()
                .map(dependency -> new AccessCatalogueView.Dependency(dependency.area(), dependency.level(),
                        dependency.requiredArea(), dependency.requiredLevel()))
                .toList();
        return new AccessCatalogueView(groups, dependencies, permissions());
    }

    /**
     * Every permission a check may require, in catalogue order: each area's View then Manage, where the area has it,
     * then {@link Permissions#OWNERSHIP_TRANSFER}. The values of the GraphQL enum {@code AccessPermission}.
     */
    public static List<String> permissions() {
        List<String> all = new ArrayList<>();
        for (Area area : Area.values()) {
            for (Level level : List.of(Level.VIEW, Level.MANAGE)) {
                if (area.canSet(level)) {
                    all.add(area.permission(level));
                }
            }
        }
        all.add(Permissions.OWNERSHIP_TRANSFER);
        return List.copyOf(all);
    }

    /** Every area with its level in {@code levels}, None included, in catalogue order. */
    public static List<AreaLevel> everyArea(AccessLevels levels) {
        List<AreaLevel> all = new ArrayList<>();
        for (Area area : Area.values()) {
            all.add(new AreaLevel(area, levels.level(area)));
        }
        return all;
    }
}
