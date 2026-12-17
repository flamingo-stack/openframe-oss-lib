package com.openframe.data.repository.apikey;

import com.openframe.data.document.apikey.ApiKey;
import com.openframe.data.exception.ApiKeyNotFoundException;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.data.mongodb.repository.Update;
import org.springframework.stereotype.Repository;

import java.time.Instant;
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

    @Override
    @Query("{ 'expiresAt': { $lt: ?0 }, 'enabled': true }")
    List<ApiKey> findExpiredKeys(Instant currentTime);

    /**
     * Disables every enabled key the user created in the tenant, so a removed user's keys stop
     * working even if the account is restored later. Tenant-first because the auth server runs
     * this on the shared cluster, where no tenant-aware template adds the tenant: the explicit
     * tenant id is the only tenant filter there.
     *
     * @return how many keys were disabled
     */
    @Query("{ 'tenantId': ?0, 'userId': ?1, 'enabled': true }")
    @Update("{ '$set': { 'enabled': false, 'updatedAt': ?2 } }")
    long disableAllByTenantIdAndUserId(String tenantId, String userId, Instant updatedAt);

    /** How many keys of the tenant hold the role ({@code access.roleId}), enabled or not. */
    long countByTenantIdAndAccessRoleId(String tenantId, String roleId);
} 