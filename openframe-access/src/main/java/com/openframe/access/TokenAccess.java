package com.openframe.access;

import com.openframe.security.access.Access;
import com.openframe.security.access.AccessUnavailableException;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.LegacyRoles;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.access.TokenAccessResolver;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Set;

/**
 * A gateway-verified token's access: a person's from this tenant's store, a device's without a role. Any other
 * token shape is refused (401); a store failure is a 503, never a 401.
 */
public class TokenAccess implements TokenAccessResolver {

    static final String ROLES_CLAIM = "roles";
    static final String USER_ID_CLAIM = "userId";
    static final String TENANT_ID_CLAIM = "tenant_id";

    private final AccessResolver resolver;

    /** Flamingo's own tenant; its staff work in every tenant but are only in their own tenant's store. */
    private final String superTenantId;

    public TokenAccess(AccessResolver resolver, String superTenantId) {
        this.resolver = resolver;
        this.superTenantId = superTenantId;
    }

    @Override
    public Access resolve(Jwt jwt) {
        List<String> roles = rolesOf(jwt);
        String tenantId = jwt.getClaimAsString(TENANT_ID_CLAIM);
        String userId = jwt.getClaimAsString(USER_ID_CLAIM);
        if (roles.contains(LegacyRoles.AGENT)) {
            return device(userId);
        }
        if (!StringUtils.hasText(tenantId) || !StringUtils.hasText(userId)) {
            throw new BadCredentialsException("The token is neither a person's nor a device's");
        }
        return person(tenantId, userId, roles);
    }

    /** No customers until the device's own one is resolved from its machine; nothing reads the scope yet. */
    private static Access device(String userId) {
        if (StringUtils.hasText(userId)) {
            throw new BadCredentialsException("A device token that also names a person");
        }
        return Access.withoutRole(PrincipalType.DEVICE, CustomerScope.of(Set.of()));
    }

    /**
     * This tenant's record of the person. Super-tenant staff are not in it: an Admin of the super tenant is Admin
     * here, as the gateway allows today; on the super tenant's own pods they are found and resolved normally.
     */
    private Access person(String tenantId, String userId, List<String> roles) {
        try {
            return resolver.resolveUser(PrincipalType.STAFF, tenantId, userId);
        } catch (UnknownUserException unknown) {
            if (isSuperTenant(tenantId) && roles.contains(LegacyRoles.ADMIN)) {
                return Access.staff(BuiltInRole.ADMIN);
            }
            throw unknown;
        } catch (AccessLookupException failure) {
            throw new AccessUnavailableException("Access lookup failed", failure);
        }
    }

    private boolean isSuperTenant(String tenantId) {
        return StringUtils.hasText(superTenantId) && superTenantId.equals(tenantId);
    }

    private static List<String> rolesOf(Jwt jwt) {
        List<String> roles = jwt.getClaimAsStringList(ROLES_CLAIM);
        return roles == null ? List.of() : roles;
    }
}
