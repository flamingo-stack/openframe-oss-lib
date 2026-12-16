package com.openframe.api.dto.mdm;

import com.openframe.data.document.device.DiskEncryptionState;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DiskEncryptionDeviceStatus {
    private String machineId;
    private String name;
    private String organizationId;
    private DiskEncryptionState state;
    private String error;
    private Instant updatedAt;
    private String incidentId;
}
