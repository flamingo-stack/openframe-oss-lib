package com.openframe.data.reactive.repository.tool;

import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import org.springframework.data.mongodb.repository.ReactiveMongoRepository;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Flux;

import java.util.Collection;

/**
 * Reactive reads of {@link ToolConnection}: which device a tool's own id belongs to (the gateway maps a Fleet host or
 * a MeshCentral node id to its OpenFrame device this way). Not tenant-aware: a shared store passes the tenant itself.
 */
@Repository
public interface ReactiveToolConnectionRepository extends ReactiveMongoRepository<ToolConnection, String> {

    /** The connections of a tool whose agent id is {@code agentToolId}; for a single-tenant store. */
    Flux<ToolConnection> findByToolTypeAndAgentToolId(ToolType toolType, String agentToolId);

    /** The connections of one tenant's tool whose agent id is one of {@code agentToolIds}, newest first. */
    Flux<ToolConnection> findByTenantIdAndToolTypeAndAgentToolIdInOrderByConnectedAtDesc(
            String tenantId, ToolType toolType, Collection<String> agentToolIds);
}
