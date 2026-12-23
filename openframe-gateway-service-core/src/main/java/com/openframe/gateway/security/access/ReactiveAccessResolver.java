package com.openframe.gateway.security.access;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.openframe.access.AccessCache;
import com.openframe.access.AccessLookupException;
import com.openframe.access.AccessMapper;
import com.openframe.access.AccessRefusedException;
import com.openframe.access.UnknownUserException;
import com.openframe.data.document.access.AccessAssignment;
import com.openframe.data.document.user.User;
import com.openframe.data.reactive.repository.access.ReactiveRoleRepository;
import com.openframe.data.reactive.repository.user.ReactiveUserRepository;
import com.openframe.security.access.Access;
import com.openframe.security.access.BuiltInRole;
import com.openframe.security.access.PrincipalType;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import reactor.core.publisher.Mono;

import java.time.Duration;

import static org.springframework.util.StringUtils.hasText;

/**
 * The gateway's reactive twin of {@code AccessResolver}: the same mapping ({@link AccessMapper}) over the reactive
 * repositories, cached per pod for a minute and evicted through the same Redis channel. Nothing blocks a Netty
 * thread: the stored role is read before the mapper runs, so the mapper's lookups are answered from memory.
 */
public class ReactiveAccessResolver implements AccessCache {

    /** How long a resolved access is reused without a change event; the same as the servlet resolver. */
    static final Duration TTL = Duration.ofSeconds(60);

    private static final long MAX_ENTRIES = 50_000;

    private final ReactiveUserRepository users;
    private final ReactiveRoleRepository roles;
    private final AsyncCache<CacheKey, Access.WithRole> cache;

    public ReactiveAccessResolver(ReactiveUserRepository users, ReactiveRoleRepository roles) {
        this.users = users;
        this.roles = roles;
        this.cache = Caffeine.newBuilder().expireAfterWrite(TTL).maximumSize(MAX_ENTRIES).buildAsync();
    }

    /**
     * A person ({@code STAFF}) or Mingo for one. Errors with {@link AccessRefusedException} (an
     * {@link UnknownUserException} for a person this tenant does not know) or {@link AccessLookupException} when the
     * store fails; a failure is not cached.
     */
    public Mono<Access.WithRole> resolveUser(PrincipalType type, String tenantId, String userId) {
        CacheKey key = new CacheKey(type, tenantId, userId);
        return Mono.deferContextual(context -> Mono.fromFuture(
                () -> cache.get(key, (k, executor) -> load(type, tenantId, userId).contextWrite(context).toFuture()),
                true));
    }

    /** The user, then the one stored role their assignment may need, then the mapping. */
    private Mono<Access.WithRole> load(PrincipalType type, String tenantId, String userId) {
        return users.findByTenantIdAndId(tenantId, userId)
                .switchIfEmpty(Mono.error(() -> new UnknownUserException(userId)))
                .flatMap(user -> storedRoleOf(user).map(stored -> AccessMapper.forUser(type, user, stored)))
                .onErrorMap(ReactiveAccessResolver::isOutage,
                        failure -> new AccessLookupException("Access lookup failed", failure));
    }

    /**
     * What {@link AccessMapper} may ask for this user: nothing without an assignment or for a locked role, the
     * tenant's edit of an editable built-in, or the custom role document.
     */
    private Mono<StoredRole> storedRoleOf(User user) {
        AccessAssignment assignment = user.getAccess();
        if (namesNoRole(assignment)) {
            return Mono.just(StoredRole.NONE);
        }
        String tenantId = user.getTenantId();
        String roleId = assignment.getRoleId();
        return BuiltInRole.byId(roleId)
                .map(builtIn -> builtInEdit(tenantId, builtIn))
                .orElseGet(() -> customRole(tenantId, roleId));
    }

    /** No assignment, or one without a role: the mapper reads no stored role. */
    private static boolean namesNoRole(AccessAssignment assignment) {
        return assignment == null || !hasText(assignment.getRoleId());
    }

    /** A locked role is never stored; an editable one may have the tenant's edit. */
    private Mono<StoredRole> builtInEdit(String tenantId, BuiltInRole builtIn) {
        if (builtIn.isLocked()) {
            return Mono.just(StoredRole.NONE);
        }
        return roles.findByTenantIdAndOverrides(tenantId, builtIn.getId())
                .map(edited -> StoredRole.override(tenantId, builtIn.getId(), edited))
                .defaultIfEmpty(StoredRole.NONE);
    }

    /** A custom role's document; none when it is gone, and the mapper then grants nothing. */
    private Mono<StoredRole> customRole(String tenantId, String roleId) {
        return roles.findByTenantIdAndId(tenantId, roleId)
                .map(custom -> StoredRole.custom(tenantId, custom))
                .defaultIfEmpty(StoredRole.NONE);
    }

    /**
     * Removes from the future map, in-flight loads included: a load started before the eviction answers its own
     * callers, and Caffeine does not put a removed future back when it completes, so it is never cached.
     */
    @Override
    public void evictUser(String tenantId, String userId) {
        cache.asMap().keySet().removeIf(key -> key.isUserOrKeyOf(tenantId, userId));
    }

    @Override
    public void evictTenant(String tenantId) {
        cache.asMap().keySet().removeIf(key -> key.isOfTenant(tenantId));
    }

    /** A refusal stays a refusal; anything else is the store failing. */
    private static boolean isOutage(Throwable failure) {
        return !(failure instanceof AccessRefusedException);
    }

    /** One cached access: who, in which tenant. */
    @AllArgsConstructor
    @EqualsAndHashCode
    static final class CacheKey {
        private final PrincipalType type;
        private final String tenantId;
        private final String id;

        boolean isOfTenant(String tenantId) {
            return this.tenantId.equals(tenantId);
        }

        /** The gateway caches no keys, but evicts as the servlet resolver does. */
        boolean isUserOrKeyOf(String tenantId, String userId) {
            return isOfTenant(tenantId) && (id.equals(userId) || type == PrincipalType.API_KEY);
        }
    }
}
