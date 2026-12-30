package com.openframe.api.security;

import com.openframe.security.access.Access;
import com.openframe.security.access.AccessJwtAuthentication;
import com.openframe.security.access.AccessLevels;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.PrincipalType;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;
import java.util.Set;

/**
 * Authentications exactly as the servlet chain builds them: with {@code openframe.access.mode=off} a plain token
 * whose authorities are its {@code roles} claim; with it on an {@link AccessJwtAuthentication}.
 */
public final class AccessAuthentications {

    /** The tenant every test caller is in. */
    public static final String TENANT = "tenant-1";

    private AccessAuthentications() {
    }

    /** Mode off: the token's {@code roles} claim, as today's converter copies it. */
    public static JwtAuthenticationToken modeOff(String userId, String... roles) {
        Jwt jwt = jwt(userId, List.of(roles));
        return new JwtAuthenticationToken(jwt, AuthorityUtils.createAuthorityList(roles));
    }

    /** Mode enforce: a person holding a built-in role, every customer. */
    public static AccessJwtAuthentication enforce(String userId, BuiltInRole role) {
        return enforce(userId, Access.staff(role));
    }

    /** Mode enforce: a person holding a role with these levels and customers. */
    public static AccessJwtAuthentication enforce(String userId, String roleId, AccessLevels levels,
                                                  CustomerScope scope) {
        return enforce(userId, new Access.WithRole(PrincipalType.STAFF, roleId, levels, scope));
    }

    /** Mode enforce with any access; the token's claim no longer grants anything. */
    public static AccessJwtAuthentication enforce(String userId, Access access) {
        Jwt jwt = jwt(userId, List.of());
        return new AccessJwtAuthentication(new JwtAuthenticationToken(jwt, List.of()), access);
    }

    /** Named customers only. */
    public static CustomerScope customers(String... organizationIds) {
        return CustomerScope.of(Set.of(organizationIds));
    }

    private static Jwt jwt(String userId, List<String> roles) {
        return Jwt.withTokenValue("t").header("alg", "none").subject(userId)
                .claim("userId", userId)
                .claim("tenant_id", TENANT)
                .claim("roles", roles)
                .build();
    }
}
