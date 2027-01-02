package com.openframe.access;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.github.benmanes.caffeine.cache.Ticker;
import com.openframe.data.document.access.Role;
import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.document.user.User;
import com.openframe.data.repository.access.RoleRepository;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.security.access.Access;
import com.openframe.security.access.PrincipalType;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Reads a person's or an API key's access from Mongo and caches it per pod for a minute; a cached key never
 * outlives its own {@code expiresAt}.
 */
@Slf4j
public class AccessResolver implements RoleLookup, AccessCache {

    /** How long a resolved access is reused without a change event. */
    static final Duration TTL = Duration.ofSeconds(60);

    private static final long MAX_ENTRIES = 50_000;

    private final UserRepository users;
    private final ApiKeyRepository apiKeys;
    private final RoleRepository roles;
    private final Clock clock;
    private final Cache<CacheKey, Entry> cache;

    /** Orders loads and evictions: a load is stamped with the value at its start, an eviction takes the next one. */
    private final AtomicLong sequence = new AtomicLong();

    /**
     * The stamp of the last eviction per scope (a tenant, a person of it, the tenant's API keys); an entry whose load
     * started before an eviction of its scope may hold what was evicted.
     */
    private final Map<String, Long> evictedAt = new ConcurrentHashMap<>();

    public AccessResolver(UserRepository users, ApiKeyRepository apiKeys, RoleRepository roles) {
        this(users, apiKeys, roles, Clock.systemUTC(), Ticker.systemTicker());
    }

    /** With the wall clock (key expiry) and the cache's ticker under the test's control. */
    AccessResolver(UserRepository users, ApiKeyRepository apiKeys, RoleRepository roles, Clock clock,
                   Ticker ticker) {
        this.users = users;
        this.apiKeys = apiKeys;
        this.roles = roles;
        this.clock = clock;
        this.cache = Caffeine.newBuilder()
                .expireAfter(new UntilKeyExpiry(clock))
                .maximumSize(MAX_ENTRIES)
                .ticker(ticker)
                .build();
    }

    /** A person ({@code STAFF}) or Mingo for one ({@code MINGO}). */
    public Access.WithRole resolveUser(PrincipalType type, String tenantId, String userId) {
        CacheKey key = new CacheKey(type, tenantId, userId);
        return cached(key, () -> userEntry(type, tenantId, userId)).getAccess();
    }

    /**
     * The access of people the caller has just read from the store, by user id. Nobody is read again and each role
     * they hold is read once; the cache is neither used nor filled, so the answer is as fresh as the given records. A
     * person who is refused (not active) is absent.
     *
     * @throws AccessLookupException when a role cannot be read
     */
    public Map<String, Access.WithRole> accessOf(PrincipalType type, Collection<User> people) {
        RoleLookup rolesOnce = new RolesReadOnce(this);
        Map<String, Access.WithRole> accessById = new HashMap<>();
        for (User person : people) {
            accessUnlessRefused(type, person, rolesOnce)
                    .ifPresent(access -> accessById.put(person.getId(), access));
        }
        return accessById;
    }

    private static Optional<Access.WithRole> accessUnlessRefused(PrincipalType type, User person, RoleLookup roles) {
        try {
            return Optional.of(AccessMapper.forUser(type, person, roles));
        } catch (AccessRefusedException refused) {
            log.debug("Person {} has no access: {}", person.getId(), refused.getMessage());
            return Optional.empty();
        } catch (RuntimeException failure) {
            throw new AccessLookupException("Access lookup failed", failure);
        }
    }

    /** An API key, checked against its owner's current access. */
    public Access.WithRole resolveApiKey(String tenantId, String keyId) {
        return resolveApiKeyWithOwner(tenantId, keyId).getAccess();
    }

    /** An API key's access and the person it belongs to, as stored; never the caller's word for the owner. */
    public ApiKeyAccess resolveApiKeyWithOwner(String tenantId, String keyId) {
        CacheKey key = new CacheKey(PrincipalType.API_KEY, tenantId, keyId);
        Entry entry = cached(key, () -> keyEntry(tenantId, keyId));
        return new ApiKeyAccess(keyId, entry.getOwnerId(), entry.getAccess());
    }

    /**
     * The cached entry, or a fresh load. An entry whose load started before the last eviction that reached it may
     * hold what was evicted, whether this call loaded it, waited for another call's load or found it cached, so it is
     * dropped.
     * A call that itself started before that eviction may still answer it; a later one reads the store again and
     * answers that read without keeping it, so an eviction always wins over a load it overlapped.
     */
    private Entry cached(CacheKey key, Supplier<Entry> load) {
        long calledAt = sequence.get();
        Entry entry = cache.get(key, k -> stamped(load));
        long lastEviction = evictedAt(key);
        if (entry.getLoadedAt() >= lastEviction) {
            return entry;
        }
        cache.asMap().remove(key, entry);
        return calledAt < lastEviction ? entry : stamped(load);
    }

    /** A load, stamped before it reads the store. */
    private Entry stamped(Supplier<Entry> load) {
        long startedAt = sequence.get();
        return lookup(load).loadedAt(startedAt);
    }

    /** The stamp of the last eviction that reached the key: of its tenant, or of its person or the tenant's keys. */
    private long evictedAt(CacheKey key) {
        String tenantId = key.getTenantId();
        String own = key.getType() == PrincipalType.API_KEY ? keysScope(tenantId) : personScope(tenantId, key.getId());
        return Math.max(evictedAt.getOrDefault(tenantId, 0L), evictedAt.getOrDefault(own, 0L));
    }

    /** Marks the scopes evicted now: every entry in them loaded before is stale from here on. */
    private void markEvicted(String... scopes) {
        long stamp = sequence.incrementAndGet();
        for (String scope : scopes) {
            evictedAt.merge(scope, stamp, Math::max);
        }
    }

    private static String personScope(String tenantId, String userId) {
        return tenantId + "/person/" + userId;
    }

    private static String keysScope(String tenantId) {
        return tenantId + "/keys";
    }

    private Entry userEntry(PrincipalType type, String tenantId, String userId) {
        Access.WithRole access = AccessMapper.forUser(type, user(tenantId, userId), this);
        return new Entry(access, userId, null, 0);
    }

    /** The key, its owner and the key's access, read from the store. */
    private Entry keyEntry(String tenantId, String keyId) {
        ApiKey apiKey = apiKey(tenantId, keyId);
        User owner = user(tenantId, apiKey.getUserId());
        Access.WithRole access = AccessMapper.forApiKey(apiKey, owner, this);
        return new Entry(access, owner.getId(), apiKey.getExpiresAt(), 0);
    }

    /** Drops a person and the tenant's keys (one may be theirs). */
    @Override
    public void evictUser(String tenantId, String userId) {
        markEvicted(personScope(tenantId, userId), keysScope(tenantId));
        cache.asMap().keySet().removeIf(key -> key.isUserOrKeyOf(tenantId, userId));
    }

    /** Drops everything cached for a tenant. */
    @Override
    public void evictTenant(String tenantId) {
        markEvicted(tenantId);
        cache.asMap().keySet().removeIf(key -> key.getTenantId().equals(tenantId));
    }

    @Override
    public Optional<Role> byId(String tenantId, String roleId) {
        return roles.findByTenantIdAndId(tenantId, roleId);
    }

    @Override
    public Optional<Role> overrideOf(String tenantId, String builtInRoleId) {
        return roles.findByTenantIdAndOverrides(tenantId, builtInRoleId);
    }

    private User user(String tenantId, String userId) {
        return users.findById(userId)
                .filter(user -> Objects.equals(user.getTenantId(), tenantId))
                .orElseThrow(() -> new UnknownUserException(userId));
    }

    private ApiKey apiKey(String tenantId, String keyId) {
        return apiKeys.findById(keyId)
                .filter(apiKey -> Objects.equals(apiKey.getTenantId(), tenantId))
                .orElseThrow(() -> new AccessRefusedException("API key not found: " + keyId));
    }

    /** Runs a lookup; any error other than a refusal becomes {@link AccessLookupException}. */
    private static Entry lookup(Supplier<Entry> resolve) {
        try {
            return resolve.get();
        } catch (AccessRefusedException refused) {
            throw refused;
        } catch (RuntimeException failure) {
            throw new AccessLookupException("Access lookup failed", failure);
        }
    }

    /** The roles of one bulk answer, each read once however many people hold it. */
    @RequiredArgsConstructor
    private static final class RolesReadOnce implements RoleLookup {

        private final RoleLookup roles;
        private final Map<RoleKey, Optional<Role>> byId = new HashMap<>();
        private final Map<RoleKey, Optional<Role>> overrides = new HashMap<>();

        @Override
        public Optional<Role> byId(String tenantId, String roleId) {
            RoleKey key = new RoleKey(tenantId, roleId);
            return byId.computeIfAbsent(key, k -> roles.byId(tenantId, roleId));
        }

        @Override
        public Optional<Role> overrideOf(String tenantId, String builtInRoleId) {
            RoleKey key = new RoleKey(tenantId, builtInRoleId);
            return overrides.computeIfAbsent(key, k -> roles.overrideOf(tenantId, builtInRoleId));
        }
    }

    /** One role of one tenant. */
    private record RoleKey(String tenantId, String roleId) {
    }

    /** An API key's resolved access and its owner's user id. */
    @Getter
    @AllArgsConstructor
    public static final class ApiKeyAccess {
        private final String keyId;
        private final String ownerId;
        private final Access.WithRole access;
    }

    /**
     * One cached access, with the owner (the person themselves for a person), a key's own expiry and the stamp of
     * the load that read it.
     */
    @Getter
    @AllArgsConstructor
    static final class Entry {
        private final Access.WithRole access;
        private final String ownerId;
        /** Null when the entry has no expiry of its own. */
        private final Instant expiresAt;
        /** The sequence value when the load started. */
        private final long loadedAt;

        /** This entry, stamped with the start of the load that read it. */
        Entry loadedAt(long startedAt) {
            return new Entry(access, ownerId, expiresAt, startedAt);
        }
    }

    /** One cached access: who, in which tenant. */
    @Getter
    @AllArgsConstructor
    @lombok.EqualsAndHashCode
    static final class CacheKey {
        private final PrincipalType type;
        private final String tenantId;
        private final String id;

        /** The person {@code userId} of the tenant, or any API key of the tenant. */
        boolean isUserOrKeyOf(String tenantId, String userId) {
            return this.tenantId.equals(tenantId) && (id.equals(userId) || type == PrincipalType.API_KEY);
        }
    }

    /** {@link #TTL}, or less when the entry's own expiry comes first; an expired key is not kept at all. */
    static final class UntilKeyExpiry implements Expiry<CacheKey, Entry> {

        private final Clock clock;

        UntilKeyExpiry(Clock clock) {
            this.clock = clock;
        }

        @Override
        public long expireAfterCreate(CacheKey key, Entry entry, long currentTime) {
            return lifetimeNanos(entry);
        }

        @Override
        public long expireAfterUpdate(CacheKey key, Entry entry, long currentTime, long currentDuration) {
            return lifetimeNanos(entry);
        }

        @Override
        public long expireAfterRead(CacheKey key, Entry entry, long currentTime, long currentDuration) {
            return currentDuration;
        }

        private long lifetimeNanos(Entry entry) {
            Instant expiresAt = entry.getExpiresAt();
            if (expiresAt == null) {
                return TTL.toNanos();
            }
            Duration untilExpiry = Duration.between(clock.instant(), expiresAt);
            if (untilExpiry.isNegative()) {
                return 0;
            }
            return Math.min(TTL.toNanos(), untilExpiry.toNanos());
        }
    }
}
