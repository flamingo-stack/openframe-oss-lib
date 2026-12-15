package com.openframe.api.dto.mdm;

import com.openframe.data.document.device.DiskEncryptionState;
import com.openframe.data.document.device.Machine;
import lombok.Builder;
import lombok.Value;

import java.time.Instant;

@Value
@Builder
public class DiskEncryptionDeviceStatus {
    Machine machine;
    DiskEncryptionState state;
    String error;
    Instant updatedAt;
    String incidentId;
}
