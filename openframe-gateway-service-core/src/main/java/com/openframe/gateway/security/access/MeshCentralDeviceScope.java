package com.openframe.gateway.security.access;

import com.openframe.data.document.device.Machine;
import com.openframe.data.document.tool.ToolConnection;
import com.openframe.data.document.tool.ToolType;
import com.openframe.data.reactive.repository.device.ReactiveMachineRepository;
import com.openframe.data.reactive.repository.tool.ReactiveToolConnectionRepository;
import com.openframe.security.access.CustomerScope;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import static org.apache.commons.lang3.StringUtils.isBlank;

/**
 * Whether a MeshCentral device is a device of the caller's customers (CU-17tkuw6jdu2). MeshCentral names a device by
 * its node id ({@code node/<domain>/<id>}); OpenFrame keeps that id as the MeshCentral connection's
 * {@code agentToolId}, and the connection names the device ({@link Machine}), whose {@code organizationId} is its
 * customer. The node id is matched exactly, as the remote window sends it: a short id without {@code node/<domain>/},
 * which MeshCentral completes with its own domain, matches nothing and so is never inside a limited scope.
 * <p>
 * Every customer: always inside, without a lookup. A limited scope: inside only when the node id names at least one
 * device and every device it names belongs to a customer of the scope; a device without a customer is outside. With
 * tenant routing on the lookup is the tenant's alone ({@code X-Tenant-Id}), and no tenant is outside, as
 * {@code RelayAccessWatcher} reads devices.
 */
@Component
@RequiredArgsConstructor
public class MeshCentralDeviceScope {

    /** MeshCentral's node id: {@code node}, a domain (empty by default) and the id, which holds no slash. */
    private static final Pattern NODE_ID = Pattern.compile("node/[^/]*/[^/]+");
    /** The lengths MeshCentral accepts for a node id ({@code common.validateString(nodeid, 8, 128)}). */
    private static final int MIN_NODE_ID = 8;
    private static final int MAX_NODE_ID = 128;

    private final ReactiveToolConnectionRepository connectionRepository;
    private final ReactiveMachineRepository machineRepository;

    @Value("${openframe.gateway.tenant-routing.enabled:false}")
    private final boolean tenantRoutingEnabled;

    /**
     * Whether every device {@code nodeId} names belongs to a customer inside {@code scope}; errors when the store
     * fails, so each caller decides what a failure means.
     */
    public Mono<Boolean> includes(CustomerScope scope, String tenantId, String nodeId) {
        if (scope.all()) {
            return Mono.just(true);
        }
        if (!isNodeId(nodeId) || (tenantRoutingEnabled && isBlank(tenantId))) {
            return Mono.just(false);
        }
        return connectionsOf(tenantId, nodeId)
                .concatMap(connection -> customerOf(tenantId, connection))
                .collectList()
                .map(customers -> allInside(scope, customers));
    }

    /** A string MeshCentral reads as a full node id. */
    static boolean isNodeId(String nodeId) {
        return nodeId != null && nodeId.length() >= MIN_NODE_ID && nodeId.length() <= MAX_NODE_ID
                && NODE_ID.matcher(nodeId).matches();
    }

    private static boolean allInside(CustomerScope scope, List<Optional<String>> customers) {
        return !customers.isEmpty() && customers.stream().allMatch(customer -> customer.filter(scope::includes).isPresent());
    }

    private Flux<ToolConnection> connectionsOf(String tenantId, String nodeId) {
        if (tenantRoutingEnabled) {
            return connectionRepository.findByTenantIdAndToolTypeAndAgentToolIdInOrderByConnectedAtDesc(tenantId,
                    ToolType.MESHCENTRAL, List.of(nodeId));
        }
        return connectionRepository.findByToolTypeAndAgentToolId(ToolType.MESHCENTRAL, nodeId);
    }

    /** The customer of the connection's device; empty when there is no such device or it has no customer. */
    private Mono<Optional<String>> customerOf(String tenantId, ToolConnection connection) {
        if (isBlank(connection.getMachineId())) {
            return Mono.just(Optional.empty());
        }
        Mono<Machine> machine = tenantRoutingEnabled
                ? machineRepository.findByTenantIdAndMachineId(tenantId, connection.getMachineId())
                : machineRepository.findByMachineId(connection.getMachineId());
        return machine
                .map(found -> Optional.ofNullable(found.getOrganizationId()))
                .defaultIfEmpty(Optional.empty());
    }
}
