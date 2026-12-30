package com.openframe.data.document.tool;
import com.openframe.data.document.TenantScoped;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.mapping.Document;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * A device's connection to an integrated tool (Fleet, MeshCentral and others) and the tool's own id for it.
 * <p>
 * Customer scope (design doc #55): a connection carries no customer; it is reached through its device. The device
 * field loads it for devices read through the customer filter, {@code ToolConnectionService} answers a lookup by the
 * connection's own id (the Relay node) or by device only for devices a limited caller can see, and the Fleet host
 * lookups run for a device already read through the filter (lock, wipe, recovery key, host inventory), for the devices
 * of customers read through it (Windows profiles), for a device being deleted, or as system work (disk encryption
 * hosts, host software cache, the devices named in an audit event).
 */
@Data
@Document(collection = "tool_connections")
@CompoundIndexes({
        @CompoundIndex(name = "tenant_tool_agent_idx", def = "{'tenantId': 1, 'toolType': 1, 'agentToolId': 1}"),
        @CompoundIndex(name = "tenant_machine_tool_idx", def = "{'tenantId': 1, 'machineId': 1, 'toolType': 1}", unique = true)
})
public class ToolConnection implements TenantScoped {
    @Id
    private String id;
    private String tenantId;
    private String machineId;
    private ToolType toolType;
    private String agentToolId;
    private ConnectionStatus status;
    private String metadata;   // JSON string for tool-specific data
    private Instant connectedAt;
    private Instant lastSyncAt;
    private Instant disconnectedAt;

    public static Map<String, String> machineIdByAgentToolId(List<ToolConnection> newestFirst) {
        return newestFirst.stream()
                .collect(Collectors.toMap(
                        ToolConnection::getAgentToolId,
                        ToolConnection::getMachineId,
                        (newest, _) -> newest));
    }
}
