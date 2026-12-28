package com.openframe.data.document.installedagents;
import com.openframe.data.document.TenantScoped;
import com.openframe.data.document.tool.ConnectionStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * An agent installed on a device and its version.
 * <p>
 * Customer scope (design doc #55): an agent carries no customer; it is reached through its device. The device field
 * loads it for devices read through the customer filter, and {@code InstalledAgentService} answers a lookup by the
 * agent's own id (the Relay node), by device or across the tenant only for devices a limited caller can see. Clients,
 * NATS listeners and the delivery router are system work.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "installed_agents")
public class InstalledAgent implements TenantScoped {
    @Id
    private String id;
    @Indexed
    private String tenantId;
    private String machineId;
    private String agentType;
    private String version;
    private ConnectionStatus status;
    private String createdAt;
    private String updatedAt;
}
