package com.openframe.security.access;

import lombok.experimental.UtilityClass;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;

import java.util.ArrayList;
import java.util.List;

/**
 * Manage implies View for every area, and today's roles imply what they allow today, so an operation annotated
 * with a catalogue permission answers today's tokens exactly as before:
 * <ul>
 *   <li>{@code ADMIN} implies every catalogue permission, at every level its area has, and {@code STAFF};</li>
 *   <li>{@code OWNER} implies {@code ADMIN} and {@link Permissions#OWNERSHIP_TRANSFER};</li>
 *   <li>{@code AGENT} implies {@code DEVICE}.</li>
 * </ul>
 * With {@code openframe.access.mode} off these come from the token's {@code roles} claim, as every check did before
 * the catalogue. In enforce they come only from the resolved access ({@link LegacyRoles}: {@code ADMIN} for Admin
 * and Owner, {@code OWNER} for the Owner in person, {@code AGENT} for a device), which already holds everything they
 * imply, so the bridge never widens a resolved access. The reactive gateway reads no {@code RoleHierarchy}, so it
 * calls {@link #create()} itself.
 */
@UtilityClass
public class AccessRoleHierarchy {

    /** The hierarchy over bare authority names, without a {@code ROLE_} prefix. */
    public static RoleHierarchy create() {
        RoleHierarchyImpl.Builder builder = RoleHierarchyImpl.withRolePrefix("");
        for (Area area : Area.values()) {
            if (area.canSet(Level.VIEW) && area.canSet(Level.MANAGE)) {
                builder.role(area.permission(Level.MANAGE)).implies(area.permission(Level.VIEW));
            }
        }
        builder.role(LegacyRoles.OWNER).implies(LegacyRoles.ADMIN, Permissions.OWNERSHIP_TRANSFER);
        builder.role(LegacyRoles.ADMIN).implies(adminImplies());
        builder.role(LegacyRoles.AGENT).implies(PrincipalType.DEVICE.authority());
        return builder.build();
    }

    /**
     * {@code STAFF} and every catalogue permission at its area's highest level (View on Audit log); Manage brings
     * View through the area rule above.
     */
    private static String[] adminImplies() {
        List<String> implied = new ArrayList<>();
        implied.add(PrincipalType.STAFF.authority());
        for (Area area : Area.values()) {
            implied.add(area.permission(area.highestLevel()));
        }
        return implied.toArray(String[]::new);
    }
}
