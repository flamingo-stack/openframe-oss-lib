package com.openframe.security.access;

import lombok.experimental.UtilityClass;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Today's {@code ADMIN}, {@code OWNER} and {@code AGENT} authorities, derived from the resolved access instead of
 * the token's {@code roles} claim, so a stale or edited claim never grants them. A person without an assignment
 * gets exactly what the claim gives today.
 */
@UtilityClass
public class LegacyRoles {

    public static final String ADMIN = "ADMIN";
    public static final String OWNER = "OWNER";
    public static final String AGENT = "AGENT";

    /** {@code ADMIN} for Owner and Admin, {@code OWNER} for the Owner in person, {@code AGENT} for a device. */
    public static Set<String> of(Access access) {
        Set<String> roles = new LinkedHashSet<>();
        if (access instanceof Access.WithRole withRole) {
            if (withRole.isAdmin()) {
                roles.add(ADMIN);
            }
            if (withRole.isOwner() && withRole.type() == PrincipalType.STAFF) {
                roles.add(OWNER);
            }
        } else if (access.type() == PrincipalType.DEVICE) {
            roles.add(AGENT);
        }
        return roles;
    }
}
