package com.openframe.security.access;

import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;

/**
 * Manage implies View, for every area that has both: {@code DEVICES_MANAGE > DEVICES_VIEW}. The only place
 * levels are expanded; method security and the gateway read it, so no resolver or service adds View by hand.
 */
public final class AccessRoleHierarchy {

    private AccessRoleHierarchy() {
    }

    public static RoleHierarchy create() {
        RoleHierarchyImpl.Builder builder = RoleHierarchyImpl.withRolePrefix("");
        for (Area area : Area.values()) {
            if (area.allows(Level.VIEW)) {
                builder.role(area.permission(Level.MANAGE)).implies(area.permission(Level.VIEW));
            }
        }
        return builder.build();
    }
}
