package com.openframe.security.access;

import lombok.experimental.UtilityClass;

import java.util.EnumSet;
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

    /** The principal types that carry today's {@code ADMIN}: a person and Mingo acting for one. */
    private static final Set<PrincipalType> ADMIN_TYPES = EnumSet.of(PrincipalType.STAFF, PrincipalType.MINGO);

    /**
     * {@code ADMIN} for a person or Mingo holding Owner or Admin, {@code OWNER} for the Owner in person, {@code AGENT}
     * for a device. An API key gets none, whatever its role: {@code ADMIN} implies {@code STAFF} in the access role
     * hierarchy, and a key acts only through its catalogue permissions and the {@code API_KEY} type.
     */
    public static Set<String> of(Access access) {
        Set<String> roles = new LinkedHashSet<>();
        if (access instanceof Access.WithRole withRole) {
            if (withRole.isAdmin() && ADMIN_TYPES.contains(withRole.type())) {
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
