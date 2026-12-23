package com.openframe.data.reactive.repository.agent;

import com.openframe.data.document.agent.AgentTokenKey;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.data.mongodb.repository.ReadPreference;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;

@Repository
public interface ReactiveAgentTokenKeyRepository extends ReactiveMongoRepository<AgentTokenKey, String> {

    @ReadPreference("primary")
    Flux<AgentTokenKey> findByTenantIdAndActiveTrue(String tenantId);
}
