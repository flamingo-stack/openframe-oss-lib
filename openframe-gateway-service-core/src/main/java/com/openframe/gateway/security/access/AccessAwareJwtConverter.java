package com.openframe.gateway.security.access;

import com.openframe.access.AccessRefusedException;
import com.openframe.security.access.AccessJwtAuthentication;
import com.openframe.security.access.AccessMode;
import com.openframe.security.access.LegacyRoles;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

/**
 * The gateway's token conversion with the resolved access logged ({@code SHADOW}) or applied ({@code ENFORCE}).
 * In enforce {@code ROLE_ADMIN}, {@code ROLE_OWNER} and {@code ROLE_AGENT} come from the access
 * ({@link LegacyRoles}), never from the token's {@code roles} claim, next to the catalogue authorities. The mode is
 * read per request ({@link AccessModes}: the tenant's own mode, else the global one); a request whose mode is off gets
 * today's conversion alone. With every request off this class is not used at all.
 */
@Slf4j
public class AccessAwareJwtConverter implements Converter<Jwt, Mono<AbstractAuthenticationToken>> {

    /** The prefix the gateway's {@code hasRole} checks read. */
    public static final String ROLE_PREFIX = "ROLE_";

    private static final String ROLES_CLAIM = "roles";
    private static final String USER_ID_CLAIM = "userId";
    private static final String TENANT_ID_CLAIM = "tenant_id";
    private static final Set<String> LEGACY_ROLES = Set.of(LegacyRoles.ADMIN, LegacyRoles.OWNER, LegacyRoles.AGENT);

    /**
     * How long a request waits for the shadow resolution before today's token answers anyway. A cached access answers
     * at once and a cold one is one or two indexed reads; only a slow or hanging store reaches this, and the
     * driver's own timeouts are tens of seconds. The load itself goes on and fills the cache for the next request.
     */
    static final Duration SHADOW_TIMEOUT = Duration.ofMillis(500);

    private final Converter<Jwt, Mono<AbstractAuthenticationToken>> legacy;
    private final AccessModes modes;
    private final ReactiveTokenAccess resolver;

    /** One mode for every request. */
    public AccessAwareJwtConverter(Converter<Jwt, Mono<AbstractAuthenticationToken>> legacy, AccessMode mode,
                                   ReactiveTokenAccess resolver) {
        this(legacy, AccessModes.global(mode), resolver);
    }

    /** The mode of each request from {@code modes}. */
    public AccessAwareJwtConverter(Converter<Jwt, Mono<AbstractAuthenticationToken>> legacy, AccessModes modes,
                                   ReactiveTokenAccess resolver) {
        if (modes.allOff()) {
            throw new IllegalArgumentException("With the access mode off the gateway uses today's converter");
        }
        this.legacy = Objects.requireNonNull(legacy, "legacy");
        this.modes = modes;
        this.resolver = Objects.requireNonNull(resolver, "resolver");
    }

    @Override
    public Mono<AbstractAuthenticationToken> convert(Jwt jwt) {
        return modes.current().flatMap(mode -> convert(jwt, mode));
    }

    private Mono<AbstractAuthenticationToken> convert(Jwt jwt, AccessMode mode) {
        Mono<AbstractAuthenticationToken> today = Objects.requireNonNull(legacy.convert(jwt), "legacy conversion");
        if (mode == AccessMode.OFF) {
            return today;
        }
        if (mode == AccessMode.SHADOW) {
            return today.flatMap(token -> shadow(jwt).thenReturn(token));
        }
        return today.flatMap(token -> resolver.resolve(jwt)
                .onErrorMap(AccessRefusedException.class, refused -> new UserAccessRefusedException(jwt, refused))
                .map(access -> new AccessJwtAuthentication((JwtAuthenticationToken) token, access, ROLE_PREFIX)));
    }

    /**
     * Resolves and logs any difference from today; whatever happens, completes empty so today's token answers, and
     * within {@link #SHADOW_TIMEOUT}, so shadow never slows a request down by more than that.
     */
    private Mono<Void> shadow(Jwt jwt) {
        return resolver.resolve(jwt)
                .timeout(SHADOW_TIMEOUT)
                .doOnNext(access -> logIfRolesDiffer(jwt, LegacyRoles.of(access)))
                .then()
                .onErrorResume(failure -> ignoreShadowFailure(jwt, failure));
    }

    /** Logs a shadow refusal or failure and completes empty, so today's token still answers. */
    private static Mono<Void> ignoreShadowFailure(Jwt jwt, Throwable failure) {
        logShadowFailure(jwt, failure);
        return Mono.empty();
    }

    private static void logIfRolesDiffer(Jwt jwt, Set<String> resolved) {
        Set<String> today = rolesClaim(jwt);
        if (!today.equals(resolved)) {
            log.warn("Access shadow: roles differ for user {} tenant {}: token {} resolved {}",
                    jwt.getClaimAsString(USER_ID_CLAIM), jwt.getClaimAsString(TENANT_ID_CLAIM), today, resolved);
        }
    }

    private static void logShadowFailure(Jwt jwt, Throwable failure) {
        if (failure instanceof TimeoutException) {
            log.warn("Access shadow: resolution took longer than {} for user {} tenant {}; today's token answered",
                    SHADOW_TIMEOUT, jwt.getClaimAsString(USER_ID_CLAIM), jwt.getClaimAsString(TENANT_ID_CLAIM));
            return;
        }
        if (failure instanceof AuthenticationException refused) {
            log.warn("Access shadow: would answer {} for user {} tenant {}: {}", refused.getClass().getSimpleName(),
                    jwt.getClaimAsString(USER_ID_CLAIM), jwt.getClaimAsString(TENANT_ID_CLAIM), refused.getMessage());
            return;
        }
        log.error("Access shadow: resolution failed for user {} tenant {}",
                jwt.getClaimAsString(USER_ID_CLAIM), jwt.getClaimAsString(TENANT_ID_CLAIM), failure);
    }

    /** The legacy roles the token carries; only these three ever mean anything. */
    private static Set<String> rolesClaim(Jwt jwt) {
        List<String> roles = jwt.getClaimAsStringList(ROLES_CLAIM);
        if (roles == null) {
            return Set.of();
        }
        return roles.stream().filter(LEGACY_ROLES::contains).collect(Collectors.toSet());
    }
}
