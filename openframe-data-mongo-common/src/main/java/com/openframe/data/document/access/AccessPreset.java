package com.openframe.data.document.access;

import com.openframe.data.document.user.UserRole;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.List;

/**
 * The access a new person gets when nobody chose one: on an invitation sent without a role, on SSO first
 * sign-in and on SSO join. A tenant picks one of these four (design doc #55, section 3; PM, comment #187).
 */
@Getter
@RequiredArgsConstructor
public enum AccessPreset {

    /** Admin, every customer: today's behaviour. */
    ADMIN_ALL_CUSTOMERS("ADMIN", true),

    /** Technician, every customer, including ones added later: the default (decided 14 Dec). */
    TECHNICIAN_ALL_CUSTOMERS("TECHNICIAN", true),

    /** Technician with no customers until an Admin adds some. */
    TECHNICIAN_NO_CUSTOMERS("TECHNICIAN", false),

    /** Read-only, every customer. */
    READ_ONLY_ALL_CUSTOMERS("READ_ONLY", true);

    /** The default on existing and new tenants alike. */
    public static final AccessPreset DEFAULT = TECHNICIAN_ALL_CUSTOMERS;

    /** The built-in role id. */
    private final String roleId;

    /** Every customer, or none. */
    private final boolean allCustomers;

    /** The assignment stored on the person or the invitation. */
    public AccessAssignment assignment() {
        ScopeAssignment scope = allCustomers
                ? ScopeAssignment.allCustomers()
                : ScopeAssignment.builder().type(ScopeType.ORGANIZATIONS).organizationIds(List.of()).build();
        return AccessAssignment.builder().roleId(roleId).scope(scope).build();
    }

    /** The preset with this name, or {@link #DEFAULT} for null or a name this lib does not know. */
    public static AccessPreset parse(String name) {
        if (name == null) {
            return DEFAULT;
        }
        for (AccessPreset preset : values()) {
            if (preset.name().equals(name)) {
                return preset;
            }
        }
        return DEFAULT;
    }

    /** The legacy {@code roles} a person holding this preset carries. */
    public List<UserRole> legacyRoles() {
        return LegacyRoleProjection.rolesFor(roleId);
    }
}
