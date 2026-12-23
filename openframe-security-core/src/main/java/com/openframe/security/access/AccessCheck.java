package com.openframe.security.access;

import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;

import java.util.Objects;

/**
 * Whether an authentication holds an authority, through the access role hierarchy: for the authorization beans
 * whose rule picks the permission from the object (a tag's entity type, a Relay id's type), so they answer exactly
 * as {@code hasAuthority} would on the operation.
 */
public final class AccessCheck {

    private final RoleHierarchy hierarchy;

    public AccessCheck(RoleHierarchy hierarchy) {
        this.hierarchy = Objects.requireNonNull(hierarchy, "hierarchy");
    }

    /** Whether {@code authentication} holds {@code authority} directly or through the hierarchy; false for null. */
    public boolean has(Authentication authentication, String authority) {
        if (authentication == null || !authentication.isAuthenticated()) {
            return false;
        }
        return hierarchy.getReachableGrantedAuthorities(authentication.getAuthorities()).stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch(authority::equals);
    }
}
