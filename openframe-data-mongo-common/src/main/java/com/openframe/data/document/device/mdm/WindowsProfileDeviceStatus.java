package com.openframe.data.document.device.mdm;

import com.openframe.data.document.TenantScoped;
import lombok.Data;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** Stores the latest delivery and failure state of a Windows profile on a PC. */
@Data
@Document(collection = "windows_profile_device_status")
@CompoundIndex(name = "tenant_windows_profile_status",
        def = "{'tenantId': 1, 'profileUuid': 1, 'removed': 1, 'status': 1, 'machineId': 1}")
@CompoundIndex(name = "tenant_windows_profile_machine",
        def = "{'tenantId': 1, 'machineId': 1, 'removed': 1, 'profileUuid': 1}")
public class WindowsProfileDeviceStatus implements TenantScoped {

    @Id
    private String id;
    @Version
    private Long version;
    private String tenantId;
    private String profileUuid;
    private String profileName;
    private long fleetHostId;
    private String machineId;
    private WindowsProfileStatus status;
    private String detail;
    private Instant updatedAt;
    private String sourcePosition;
    private boolean snapshot;
    private boolean removed;
    private String failureCycleId;
    @Setter
    private Instant unlinkedFailureAt;
}
