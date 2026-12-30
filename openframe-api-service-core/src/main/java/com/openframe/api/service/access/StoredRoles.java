package com.openframe.api.service.access;

import com.openframe.access.RoleLookup;
import com.openframe.data.document.access.Role;
import com.openframe.data.repository.access.RoleRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * The tenant's stored roles for {@code AccessMapper}, read straight from the store: the role pages and the grant
 * rules need them whatever {@code openframe.access.mode} is, and the cached resolver exists only when it is on.
 */
@Component
@RequiredArgsConstructor
public class StoredRoles implements RoleLookup {

    private final RoleRepository roleRepository;

    @Override
    public Optional<Role> byId(String tenantId, String roleId) {
        return roleRepository.findByTenantIdAndId(tenantId, roleId)
                .filter(role -> role.getOverrides() == null);
    }

    @Override
    public Optional<Role> overrideOf(String tenantId, String builtInRoleId) {
        return roleRepository.findByTenantIdAndOverrides(tenantId, builtInRoleId);
    }
}
