package com.openframe.api.service.access;

/** Told after a role's levels changed or the role was deleted, once the cached access is evicted. */
@FunctionalInterface
public interface RoleChangeListener {

    /** The role {@code roleId} of {@code tenantId} changed. */
    void roleChanged(String tenantId, String roleId);
}
