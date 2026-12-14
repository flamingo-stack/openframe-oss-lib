package com.openframe.access;

import com.openframe.data.document.access.Role;

import java.util.Optional;

/**
 * Where {@link AccessMapper} reads stored roles from: the blocking repository here, a reactive one in the gateway.
 */
public interface RoleLookup {

    /** A custom role of the tenant. */
    Optional<Role> byId(String tenantId, String roleId);

    /** The tenant's edited copy of a built-in role, if it has one. */
    Optional<Role> overrideOf(String tenantId, String builtInRoleId);
}
