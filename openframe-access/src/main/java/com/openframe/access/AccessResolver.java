package com.openframe.access;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.openframe.data.document.access.Role;
import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.document.user.User;
import com.openframe.data.repository.access.RoleRepository;
import com.openframe.data.repository.apikey.ApiKeyRepository;
import com.openframe.data.repository.user.UserRepository;
import com.openframe.security.access.Access;
import com.openframe.security.access.PrincipalType;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * The access of a person, Mingo for a person, or an API key, read from Mongo and cached per pod for a minute.
 * {@link AccessCacheInvalidation} evicts earlier across pods when access changes; the expiry is the backstop.
 * A datastore error refuses the request with {@link AccessLookupException}, never lets it through.
 */
public class AccessResolver implements RoleLookup {

    /** How long a resolved access is reused without a change event. */
    static final Duration TTL = Duration.ofSeconds(60);

    private static final long MAX_ENTRIES = 50_000;

    private final UserRepository users;
    private final ApiKeyRepository apiKeys;
    private final RoleRepository roles;
    private final Cache<CacheKey, Access.WithRole> cache;

    public AccessResolver(UserRepository users, ApiKeyRepository apiKeys, RoleRepository roles) {
        this(users, apiKeys, roles, Caffeine.newBuilder().expireAfterWrite(TTL).maximumSize(MAX_ENTRIES).build());
    }

    AccessResolver(UserRepository users, ApiKeyRepository apiKeys, RoleRepository roles,
                   Cache<CacheKey, Access.WithRole> cache) {
        this.users = users;
        this.apiKeys = apiKeys;
        this.roles = roles;
        this.cache = cache;
    }

    /**
     * A person ({@code STAFF}) or Mingo acting for one ({@code MINGO}).
     *
     * @throws AccessRefusedException for an unknown or inactive person, or a person of another tenant
     * @throws AccessLookupException  when the store can't be read
     */
    public Access.WithRole resolveUser(PrincipalType type, String tenantId, String userId) {
        CacheKey key = new CacheKey(type, tenantId, userId);
        return cache.get(key, k -> lookup(() -> AccessMapper.forUser(type, user(tenantId, userId), this)));
    }

    /**
     * An API key, checked against its owner's current access.
     *
     * @throws AccessRefusedException for an unknown or disabled key, an inactive owner, or a key wider than it
     * @throws AccessLookupException  when the store can't be read
     */
    public Access.WithRole resolveApiKey(String tenantId, String keyId) {
        CacheKey key = new CacheKey(PrincipalType.API_KEY, tenantId, keyId);
        return cache.get(key, k -> lookup(() -> keyAccess(tenantId, keyId)));
    }

    /** The key, its owner and the key's access, read from the store. */
    private Access.WithRole keyAccess(String tenantId, String keyId) {
        ApiKey apiKey = apiKey(tenantId, keyId);
        return AccessMapper.forApiKey(apiKey, user(tenantId, apiKey.getUserId()), this);
    }

    /** Drops what is cached for a person, and the tenant's keys, since one of them may be the person's. */
    public void evictUser(String tenantId, String userId) {
        cache.asMap().keySet().removeIf(key -> key.tenantId().equals(tenantId)
                && (key.id().equals(userId) || key.type() == PrincipalType.API_KEY));
    }

    /** Drops everything cached for a tenant: a role was edited, or a key changed. */
    public void evictTenant(String tenantId) {
        cache.asMap().keySet().removeIf(key -> key.tenantId().equals(tenantId));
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
                .orElseThrow(() -> new AccessRefusedException("user not found: " + userId));
    }

    private ApiKey apiKey(String tenantId, String keyId) {
        return apiKeys.findById(keyId)
                .filter(apiKey -> Objects.equals(apiKey.getTenantId(), tenantId))
                .orElseThrow(() -> new AccessRefusedException("API key not found: " + keyId));
    }

    /** Runs a lookup; a refusal passes through, anything else is an outage, reported where it is handled. */
    private static Access.WithRole lookup(Supplier<Access.WithRole> resolve) {
        try {
            return resolve.get();
        } catch (AccessRefusedException refused) {
            throw refused;
        } catch (RuntimeException failure) {
            throw new AccessLookupException("Access lookup failed", failure);
        }
    }

    /** One cached access: who, in which tenant. */
    record CacheKey(PrincipalType type, String tenantId, String id) {
    }
}
