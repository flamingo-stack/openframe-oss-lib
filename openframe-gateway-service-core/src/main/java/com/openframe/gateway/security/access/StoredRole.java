package com.openframe.gateway.security.access;

import com.openframe.access.RoleLookup;
import com.openframe.data.document.access.Role;

import java.util.Objects;
import java.util.Optional;

/** The one stored role a user's assignment needs, read ahead, as {@link RoleLookup} for the mapper. */
final class StoredRole implements RoleLookup {

    /** Nothing stored: no assignment, a locked role, or a role that is gone. */
    static final StoredRole NONE = new StoredRole(null, null, null, null);

    private final String tenantId;
    private final String customRoleId;
    private final String overriddenRoleId;
    private final Role role;

    private StoredRole(String tenantId, String customRoleId, String overriddenRoleId, Role role) {
        this.tenantId = tenantId;
        this.customRoleId = customRoleId;
        this.overriddenRoleId = overriddenRoleId;
        this.role = role;
    }

    static StoredRole custom(String tenantId, Role role) {
        return new StoredRole(tenantId, role.getId(), null, role);
    }

    static StoredRole override(String tenantId, String builtInRoleId, Role role) {
        return new StoredRole(tenantId, null, builtInRoleId, role);
    }

    @Override
    public Optional<Role> byId(String tenantId, String roleId) {
        return isFor(tenantId, customRoleId, roleId) ? Optional.of(role) : Optional.empty();
    }

    @Override
    public Optional<Role> overrideOf(String tenantId, String builtInRoleId) {
        return isFor(tenantId, overriddenRoleId, builtInRoleId) ? Optional.of(role) : Optional.empty();
    }

    private boolean isFor(String tenantId, String readRoleId, String askedRoleId) {
        return role != null && Objects.equals(this.tenantId, tenantId) && Objects.equals(readRoleId, askedRoleId);
    }
}
