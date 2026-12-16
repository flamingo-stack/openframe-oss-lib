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

/** Reads a person's or an API key's access from Mongo and caches it per pod for a minute. */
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

    /** A person ({@code STAFF}) or Mingo for one ({@code MINGO}). */
    public Access.WithRole resolveUser(PrincipalType type, String tenantId, String userId) {
        CacheKey key = new CacheKey(type, tenantId, userId);
        return cache.get(key, k -> lookup(() -> AccessMapper.forUser(type, user(tenantId, userId), this)));
    }

    /** An API key, checked against its owner's current access. */
    public Access.WithRole resolveApiKey(String tenantId, String keyId) {
        CacheKey key = new CacheKey(PrincipalType.API_KEY, tenantId, keyId);
        return cache.get(key, k -> lookup(() -> keyAccess(tenantId, keyId)));
    }

    /** The key, its owner and the key's access, read from the store. */
    private Access.WithRole keyAccess(String tenantId, String keyId) {
        ApiKey apiKey = apiKey(tenantId, keyId);
        return AccessMapper.forApiKey(apiKey, user(tenantId, apiKey.getUserId()), this);
    }

    /** Drops a person and the tenant's keys (one may be theirs). */
    public void evictUser(String tenantId, String userId) {
        cache.asMap().keySet().removeIf(key -> key.tenantId().equals(tenantId)
                && (key.id().equals(userId) || key.type() == PrincipalType.API_KEY));
    }

    /** Drops everything cached for a tenant. */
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

    /** Runs a lookup; any error other than a refusal becomes {@link AccessLookupException}. */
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
