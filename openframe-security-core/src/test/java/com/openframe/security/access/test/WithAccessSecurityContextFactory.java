package com.openframe.security.access.test;

import com.openframe.security.access.Access;
import com.openframe.security.access.AccessAuthentication;
import com.openframe.security.access.AccessJwtAuthentication;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.CustomerScope;
import com.openframe.security.access.LegacyRoles;
import com.openframe.security.access.PrincipalType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.DelegatingJwtGrantedAuthoritiesConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.test.context.support.WithSecurityContextFactory;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * Builds the authentication of {@link WithAccess} the way the services do: a token through today's converter and
 * then {@code AccessJwtAuthentication} (as {@code openframe.access.mode=enforce}), an API key through
 * {@link AccessAuthentication#forApiKey}.
 */
public class WithAccessSecurityContextFactory implements WithSecurityContextFactory<WithAccess> {

    private static final String ROLES_CLAIM = "roles";

    @Override
    public SecurityContext createSecurityContext(WithAccess annotation) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication(annotation));
        return context;
    }

    /** The authentication the real chain builds for this caller. */
    public static Authentication authentication(WithAccess annotation) {
        Access access = accessOf(annotation);
        if (isApiKey(access)) {
            return AccessAuthentication.forApiKey(annotation.userId(), annotation.tenantId(), (Access.WithRole) access);
        }
        Jwt jwt = tokenOf(annotation, access);
        JwtAuthenticationToken today = (JwtAuthenticationToken) legacyConverter().convert(jwt);
        return new AccessJwtAuthentication(today, access);
    }

    /** An API key's access; only a role holder can be one. */
    private static boolean isApiKey(Access access) {
        return access instanceof Access.WithRole && access.type() == PrincipalType.API_KEY;
    }

    /** The resolved access: a built-in role at its template, or a device without one. */
    static Access accessOf(WithAccess annotation) {
        if (annotation.type() == PrincipalType.DEVICE) {
            return Access.withoutRole(PrincipalType.DEVICE, CustomerScope.of(Set.of()));
        }
        BuiltInRole role = BuiltInRole.byId(annotation.role())
                .orElseThrow(() -> new IllegalArgumentException("not a built-in role: " + annotation.role()));
        if (isLockedWithCustomers(role, annotation)) {
            throw new IllegalArgumentException("@WithAccess(role = \"" + role.getId() + "\") always has every customer;"
                    + " drop customers, or use TECHNICIAN or READ_ONLY to test a scoped person");
        }
        return new Access.WithRole(annotation.type(), role.getId(), role.getTemplateLevels(), scopeOf(annotation));
    }

    /** Owner and Admin cannot be scoped: naming customers for them is a mistake in the test, not a scope. */
    private static boolean isLockedWithCustomers(BuiltInRole role, WithAccess annotation) {
        return role.isLocked() && annotation.customers().length > 0;
    }

    private static CustomerScope scopeOf(WithAccess annotation) {
        if (annotation.customers().length == 0) {
            return CustomerScope.allCustomers();
        }
        return CustomerScope.of(Set.of(annotation.customers()));
    }

    /** A token shaped like the auth server's: a person's names the tenant and the user, a device's neither. */
    private static Jwt tokenOf(WithAccess annotation, Access access) {
        List<String> roles = List.copyOf(LegacyRoles.of(access));
        Jwt.Builder token = Jwt.withTokenValue("with-access")
                .header("alg", "none")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .claim("scope", "openid")
                .claim(ROLES_CLAIM, roles);
        if (access.type() == PrincipalType.DEVICE) {
            return token.subject("machine-1").claim("machine_id", "machine-1").build();
        }
        return token.subject(annotation.userId())
                .claim("userId", annotation.userId())
                .claim("tenant_id", annotation.tenantId())
                .build();
    }

    /** Today's servlet converter ({@code GatewayAuthSecurityConfig}): scopes and the bare {@code roles} claim. */
    private static JwtAuthenticationConverter legacyConverter() {
        JwtGrantedAuthoritiesConverter roleAuthorities = new JwtGrantedAuthoritiesConverter();
        roleAuthorities.setAuthoritiesClaimName(ROLES_CLAIM);
        roleAuthorities.setAuthorityPrefix("");
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(
                new DelegatingJwtGrantedAuthoritiesConverter(new JwtGrantedAuthoritiesConverter(), roleAuthorities));
        return converter;
    }
}
