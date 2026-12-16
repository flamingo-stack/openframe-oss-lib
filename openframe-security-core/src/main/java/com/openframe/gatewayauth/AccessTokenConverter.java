package com.openframe.gatewayauth;

import com.openframe.security.access.Access;
import com.openframe.security.access.AccessJwtAuthentication;
import com.openframe.security.access.AccessMode;
import com.openframe.security.access.LegacyRoles;
import com.openframe.security.access.TokenAccessResolver;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Today's token conversion, with the resolved access logged ({@code SHADOW}) or applied ({@code ENFORCE}). */
@Slf4j
class AccessTokenConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    private static final String ROLES_CLAIM = "roles";
    private static final String USER_ID_CLAIM = "userId";
    private static final String TENANT_ID_CLAIM = "tenant_id";

    private final Converter<Jwt, AbstractAuthenticationToken> legacy;
    private final AccessMode mode;
    private final TokenAccessResolver resolver;

    AccessTokenConverter(Converter<Jwt, AbstractAuthenticationToken> legacy, AccessMode mode,
                         TokenAccessResolver resolver) {
        this.legacy = legacy;
        this.mode = mode;
        this.resolver = mode == AccessMode.OFF ? null : Objects.requireNonNull(resolver, "resolver");
    }

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        JwtAuthenticationToken token = (JwtAuthenticationToken) legacy.convert(jwt);
        return switch (mode) {
            case OFF -> token;
            case SHADOW -> shadow(jwt, token);
            case ENFORCE -> new AccessJwtAuthentication(token, resolver.resolve(jwt));
        };
    }

    /** Resolves and logs any difference from today; whatever happens, today's token answers. */
    private JwtAuthenticationToken shadow(Jwt jwt, JwtAuthenticationToken token) {
        try {
            Access access = resolver.resolve(jwt);
            Set<String> today = new HashSet<>(rolesClaim(jwt));
            Set<String> resolved = LegacyRoles.of(access);
            if (!today.equals(resolved)) {
                log.warn("Access shadow: roles differ for user {} tenant {}: token {} resolved {}",
                        jwt.getClaimAsString(USER_ID_CLAIM), jwt.getClaimAsString(TENANT_ID_CLAIM), today, resolved);
            }
        } catch (AuthenticationException refused) {
            log.warn("Access shadow: would answer {} for user {} tenant {}: {}", refused.getClass().getSimpleName(),
                    jwt.getClaimAsString(USER_ID_CLAIM), jwt.getClaimAsString(TENANT_ID_CLAIM), refused.getMessage());
        } catch (RuntimeException failure) {
            log.error("Access shadow: resolution failed for user {} tenant {}",
                    jwt.getClaimAsString(USER_ID_CLAIM), jwt.getClaimAsString(TENANT_ID_CLAIM), failure);
        }
        return token;
    }

    /** The legacy roles the token carries; only these three ever mean anything. */
    private static List<String> rolesClaim(Jwt jwt) {
        List<String> roles = jwt.getClaimAsStringList(ROLES_CLAIM);
        if (roles == null) {
            return List.of();
        }
        return roles.stream()
                .filter(AccessTokenConverter::isLegacyRole)
                .toList();
    }

    private static boolean isLegacyRole(String role) {
        return LegacyRoles.ADMIN.equals(role) || LegacyRoles.OWNER.equals(role) || LegacyRoles.AGENT.equals(role);
    }
}
