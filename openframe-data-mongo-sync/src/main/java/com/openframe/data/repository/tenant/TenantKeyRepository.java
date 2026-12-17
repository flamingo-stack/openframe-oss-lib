package com.openframe.data.repository.tenant;

import com.openframe.data.document.tenant.TenantKey;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;

@Repository
public interface TenantKeyRepository extends MongoRepository<TenantKey, String> {
    Optional<TenantKey> findFirstByTenantIdAndActiveTrue(String tenantId);

    /**
     * The tenant's key under this kid if its JWKS publishes it: active, pending, or retired by rotation after
     * {@code graceStart}. Revoked keys (inactive, no retiredAt) never match.
     */
    @Query("{ 'tenantId': ?0, 'keyId': ?1, '$or': [ { 'active': true }, { 'pending': true }, { 'retiredAt': { '$gt': ?2 } } ] }")
    Optional<TenantKey> findPublished(String tenantId, String keyId, Instant graceStart);
}
