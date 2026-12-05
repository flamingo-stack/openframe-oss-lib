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

    /** Returns the number of keys disabled; keys already disabled are left as they are. */
    @Query("{ 'userId': ?0, 'enabled': true }")
    @Update("{ '$set': { 'enabled': false, 'updatedAt': ?1 } }")
    long disableAllByUserId(String userId, Instant updatedAt);
} 