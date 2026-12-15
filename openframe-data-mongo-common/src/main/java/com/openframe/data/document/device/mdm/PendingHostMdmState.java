package com.openframe.data.document.device.mdm;

import com.openframe.data.document.TenantScoped;
import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

// The latest Fleet MDM state of a Windows PC whose machine is not registered yet
@Data
@Document(collection = PendingHostMdmState.COLLECTION)
public class PendingHostMdmState implements TenantScoped {

    public static final String COLLECTION = "pending_host_mdm_states";

    @Id
    private String id;
    private String tenantId;
    private long fleetHostId;
    private HostMdmFacts hostMdm;
    private HostDiskEncryptionFacts diskEncryption;

    public static String idOf(String tenantId, long fleetHostId) {
        return tenantId + ":" + fleetHostId;
    }
}
