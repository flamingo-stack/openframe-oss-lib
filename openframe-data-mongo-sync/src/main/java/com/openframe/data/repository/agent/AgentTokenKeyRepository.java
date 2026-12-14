package com.openframe.data.repository.agent;

import com.openframe.data.document.agent.AgentTokenKey;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.ReadPreference;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface AgentTokenKeyRepository extends MongoRepository<AgentTokenKey, String> {

    @ReadPreference("primary")
    Optional<AgentTokenKey> findFirstByTenantIdAndActiveTrue(String tenantId);

    @ReadPreference("primary")
    Optional<AgentTokenKey> findByTenantIdAndKeyIdAndActiveTrue(String tenantId, String keyId);
}
