package com.openframe.data.document.device.mdm;

import com.openframe.data.document.TenantScoped;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** A deleted or wiped Windows device whose Fleet host is still to be deleted, once its agent no longer runs. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = FleetHostDeletion.COLLECTION)
@CompoundIndex(name = "fleet_host_deletions_tenant_requested", def = "{'tenantId': 1, 'requestedAt': 1}")
public class FleetHostDeletion implements TenantScoped {

    public static final String COLLECTION = "fleet_host_deletions";

    @Id
    private String id;
    private String tenantId;
    private String machineId;
    private String enrollmentId;
    private long fleetHostId;
    private Instant requestedAt;
    private int attempts;
    private Instant nextAttemptAt;

    public static String idOf(String tenantId, String machineId) {
        return tenantId + ":" + machineId;
    }
}
