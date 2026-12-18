package com.openframe.data.repository.apikey;

import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.exception.ApiKeyNotFoundException;
import com.openframe.data.repository.access.RoleHolderCount;
import org.springframework.data.mongodb.repository.Aggregation;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.Update;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface ApiKeyRepository extends MongoRepository<ApiKey, String>, BaseApiKeyRepository<Optional<ApiKey>, Boolean, List<ApiKey>, String> {

    @Override
    @Query("{ '_id': ?0, 'userId': ?1 }")
    Optional<ApiKey> findByIdAndUserId(String keyId, String userId);

    default ApiKey findByIdAndUserIdOrElseThrow(String keyId, String userId) {
        return findByIdAndUserId(keyId, userId)
                .orElseThrow(() -> new ApiKeyNotFoundException(keyId, userId));
    }

    @Override
    List<ApiKey> findByUserId(String userId);

    /**
     * Any key of this tenant, whoever owns it, for a caller with API keys Manage. A derived query, so the
     * tenant-aware template adds the tenant; {@code findById} would not.
     */
    Optional<ApiKey> findByKeyId(String keyId);

    @Override
    @Query("{ 'expiresAt': { $lt: ?0 }, 'enabled': true }")
    List<ApiKey> findExpiredKeys(Instant currentTime);

    /**
     * Disables every enabled key the user created in the tenant, so a removed user's keys stop
     * working even if the account is restored later; the reason is {@code OWNER_REMOVED}, and such a key is
     * never enabled again. Tenant-first because the auth server runs
     * this on the shared cluster, where no tenant-aware template adds the tenant: the explicit
     * tenant id is the only tenant filter there.
     *
     * @return how many keys were disabled
     */
    @Query("{ 'tenantId': ?0, 'userId': ?1, 'enabled': true }")
    @Update("{ '$set': { 'enabled': false, 'disabledReason': 'OWNER_REMOVED', 'updatedAt': ?2 } }")
    long disableAllByTenantIdAndUserId(String tenantId, String userId, Instant updatedAt);

    /** The person's enabled keys that carry their own role ({@code access}); the others follow the person. */
    List<ApiKey> findByTenantIdAndUserIdAndEnabledTrueAndAccessIsNotNull(String tenantId, String userId);

    /** Every enabled key of the tenant that carries its own role, for a role edit. */
    List<ApiKey> findByTenantIdAndEnabledTrueAndAccessIsNotNull(String tenantId);

    /**
     * How many keys of the tenant, enabled or not, hold each of the roles, in one grouped count; a role no key
     * holds has no row. Names the tenant: the tenant-aware template does not filter aggregations.
     */
    @Aggregation(pipeline = {
            "{ '$match': { 'tenantId': ?0, 'access.roleId': { '$in': ?1 } } }",
            "{ '$group': { '_id': '$access.roleId', 'count': { '$sum': 1 } } }"})
    List<RoleHolderCount> countHoldersByRole(String tenantId, Collection<String> roleIds);
} 