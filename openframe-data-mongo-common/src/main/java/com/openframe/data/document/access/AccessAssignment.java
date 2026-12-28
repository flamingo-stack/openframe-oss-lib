package com.openframe.data.document.access;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * A role and customers stored on a person, an invitation or an API key. A document without one keeps today's
 * meaning (Admin or Owner with every customer), so nothing has to be migrated to ship (design doc #55, section 3).
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AccessAssignment {

    /** Staff today; client users are reserved. */
    @Builder.Default
    private UserType userType = UserType.STAFF;

    /** A built-in role id ({@code OWNER}, {@code ADMIN}, {@code TECHNICIAN}, {@code READ_ONLY}) or a role document id. */
    private String roleId;

    /** The customers the holder may touch. */
    private ScopeAssignment scope;

    /**
     * Whether the holder is limited to named customers: a scope of {@code ORGANIZATIONS} on a role other than the
     * locked Owner and Admin, which always hold every customer (the access resolver's rule, {@code BuiltInRole}).
     */
    public boolean isLimitedToCustomers() {
        boolean lockedRole = "OWNER".equals(roleId) || "ADMIN".equals(roleId);
        return !lockedRole && scope != null && scope.getType() == ScopeType.ORGANIZATIONS;
    }
}
