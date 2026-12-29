package com.openframe.access;

import com.openframe.security.access.Access;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.LegacyRoles;
import com.openframe.security.access.PrincipalType;
import com.openframe.security.authentication.ActorType;
import com.openframe.security.authentication.AuthPrincipal;
import com.openframe.security.jwt.PersonTokenClaims;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Set;

/**
 * What a verified token claims to be: a device ({@code AGENT}, no person) or a person of a tenant. Anything else is
 * refused (401). Shared by the servlet {@link TokenAccess} and the gateway's reactive resolver, so both read a token
 * the same way.
 */
public final class TokenShape {

    static final String ROLES_CLAIM = "roles";
    static final String USER_ID_CLAIM = "userId";
    static final String TENANT_ID_CLAIM = "tenant_id";

    private final boolean device;
    private final String tenantId;
    private final String userId;
    private final List<String> roles;

    private TokenShape(boolean device, String tenantId, String userId, List<String> roles) {
        this.device = device;
        this.tenantId = tenantId;
        this.userId = userId;
        this.roles = roles;
    }

    /**
     * @throws BadCredentialsException for a device token that also names a person, or a token that names no tenant
     *                                 or no person
     */
    public static TokenShape of(Jwt jwt) {
        if (PersonTokenClaims.isPersonToken(jwt)) {
            throw new BadCredentialsException(PersonTokenClaims.NOT_AN_ACCESS_TOKEN);
        }
        List<String> roles = rolesOf(jwt);
        String tenantId = jwt.getClaimAsString(TENANT_ID_CLAIM);
        String userId = jwt.getClaimAsString(USER_ID_CLAIM);
        if (roles.contains(LegacyRoles.AGENT)) {
            if (StringUtils.hasText(userId)) {
                throw new BadCredentialsException("A device token that also names a person");
            }
            return new TokenShape(true, null, null, roles);
        }
        if (!namesPerson(tenantId, userId)) {
            throw new BadCredentialsException("The token is neither a person's nor a device's");
        }
        return new TokenShape(false, tenantId, userId, roles);
    }

    /**
     * What an authenticated principal was read from: a device ({@code AGENT}, naming no person) or a person of a
     * tenant, for a caller that holds the principal and no longer the token (a Mingo tool call). The principal was
     * already authenticated, so nothing is refused here; a person the store cannot find is refused by the lookup.
     */
    public static TokenShape of(AuthPrincipal principal) {
        List<String> roles = principal.getRoles() == null ? List.of() : principal.getRoles();
        boolean device = principal.getActorType() == ActorType.AGENT || roles.contains(LegacyRoles.AGENT);
        if (device) {
            return new TokenShape(true, null, null, roles);
        }
        return new TokenShape(false, principal.getTenantId(), principal.getId(), roles);
    }

    private static boolean namesPerson(String tenantId, String userId) {
        return StringUtils.hasText(tenantId) && StringUtils.hasText(userId);
    }

    public boolean isDevice() {
        return device;
    }

    public boolean isPerson() {
        return !device;
    }

    /**
     * The person's tenant; read only after {@link #isPerson()}.
     *
     * @throws IllegalStateException for a device token, which names no person
     */
    public String tenantId() {
        requirePerson();
        return tenantId;
    }

    /**
     * The person; read only after {@link #isPerson()}.
     *
     * @throws IllegalStateException for a device token, which names no person
     */
    public String userId() {
        requirePerson();
        return userId;
    }

    private void requirePerson() {
        if (device) {
            throw new IllegalStateException("A device token names no person");
        }
    }

    /** No customers until the device's own one is resolved from its machine; nothing reads the scope yet. */
    public static Access deviceAccess() {
        return Access.withoutRole(PrincipalType.DEVICE, CustomerScope.of(Set.of()));
    }

    /**
     * A person this tenant's store does not know: super-tenant staff whose token says {@code ADMIN} are Admin here,
     * as the gateway allows today; anyone else stays refused.
     *
     * @throws UnknownUserException {@code unknown}, unless the token is a super-tenant Admin's
     */
    public Access.WithRole ofUnknownPerson(UnknownUserException unknown, String superTenantId) {
        return ofUnknownPerson(unknown, superTenantId, PrincipalType.STAFF);
    }

    /**
     * The same for {@code type}: the person ({@code STAFF}) or Mingo acting for them ({@code MINGO}).
     *
     * @throws UnknownUserException {@code unknown}, unless the token is a super-tenant Admin's
     */
    public Access.WithRole ofUnknownPerson(UnknownUserException unknown, String superTenantId, PrincipalType type) {
        if (isSuperTenantAdmin(superTenantId)) {
            BuiltInRole admin = BuiltInRole.ADMIN;
            return new Access.WithRole(type, admin.getId(), admin.getTemplateLevels(), CustomerScope.allCustomers());
        }
        throw unknown;
    }

    /** The person's legacy roles as the token named them. */
    public List<String> roles() {
        return roles;
    }

    private boolean isSuperTenantAdmin(String superTenantId) {
        boolean superTenant = StringUtils.hasText(superTenantId) && superTenantId.equals(tenantId);
        return superTenant && roles.contains(LegacyRoles.ADMIN);
    }

    private static List<String> rolesOf(Jwt jwt) {
        List<String> roles = jwt.getClaimAsStringList(ROLES_CLAIM);
        return roles == null ? List.of() : roles;
    }
}
