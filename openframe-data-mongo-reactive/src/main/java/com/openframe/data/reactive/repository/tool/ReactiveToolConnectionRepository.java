package com.openframe.data.reactive.repository.tool;

import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;

import java.util.Collection;

@Repository
public interface ReactiveToolConnectionRepository extends ReactiveMongoRepository<ToolConnection, String> {

    Flux<ToolConnection> findByTenantIdAndToolTypeAndAgentToolIdInOrderByConnectedAtDesc(
            String tenantId, ToolType toolType, Collection<String> agentToolIds);
}
