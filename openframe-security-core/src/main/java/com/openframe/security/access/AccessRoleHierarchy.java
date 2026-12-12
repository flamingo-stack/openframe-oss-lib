package com.openframe.security.access;

import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;

/**
 * Manage implies View, for every area that has both: {@code DEVICES_MANAGE > DEVICES_VIEW}. The only place
 * levels are expanded: servlet method security and {@code authorizeHttpRequests} read the bean, so no resolver
 * or service adds View by hand.
 *
 * <p>The reactive gateway does not: in Spring Security 7.1 neither {@code ServerHttpSecurity} nor reactive method
 * security consults a {@code RoleHierarchy}. A gateway rule on a permission must expand it itself, through
 * {@link #create()}.
 */
public final class AccessRoleHierarchy {

    private AccessRoleHierarchy() {
    }

    /** {@code X_MANAGE > X_VIEW} for every area with a View level; authority names without a prefix. */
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
