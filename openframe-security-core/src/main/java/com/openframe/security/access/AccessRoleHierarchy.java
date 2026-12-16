package com.openframe.security.access;

import lombok.experimental.UtilityClass;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;

/**
 * Manage implies View for every area. The reactive gateway reads no {@code RoleHierarchy}, so it calls
 * {@link #create()} itself.
 */
@UtilityClass
public class AccessRoleHierarchy {

    /** {@code X_MANAGE > X_VIEW} for every area with a View level; authority names without a prefix. */
    public static RoleHierarchy create() {
        RoleHierarchyImpl.Builder builder = RoleHierarchyImpl.withRolePrefix("");
        for (Area area : Area.values()) {
            if (area.canSet(Level.VIEW)) {
                builder.role(area.permission(Level.MANAGE)).implies(area.permission(Level.VIEW));
            }
        }
        return builder.build();
    }
}
