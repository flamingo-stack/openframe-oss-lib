package com.openframe.external.security;

import com.openframe.access.AccessResolver;
import com.openframe.security.access.Access;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.PrincipalType;

import java.util.Set;

/** API keys as the resolver returns them. */
final class ApiKeys {

    static final String TENANT = "tenant-1";
    static final String KEY_ID = "ak_test";
    static final String OWNER = "user-1";

    private ApiKeys() {
    }

    static AccessResolver.ApiKeyAccess holding(BuiltInRole role) {
        Access.WithRole access = new Access.WithRole(PrincipalType.API_KEY, role.getId(), role.getTemplateLevels(),
                CustomerScope.allCustomers());
        return new AccessResolver.ApiKeyAccess(KEY_ID, OWNER, access);
    }

    /** A key of {@code role} limited to {@code organizationIds}. */
    static AccessResolver.ApiKeyAccess holding(BuiltInRole role, String... organizationIds) {
        Access.WithRole access = new Access.WithRole(PrincipalType.API_KEY, role.getId(), role.getTemplateLevels(),
                CustomerScope.of(Set.of(organizationIds)));
        return new AccessResolver.ApiKeyAccess(KEY_ID, OWNER, access);
    }
}
