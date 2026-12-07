package com.openframe.api.dto.rmm.osupdate;

import lombok.Builder;
import lombok.Value;

// deviceCount = the four device counts together: a device is in one of them only.
@Value
@Builder
public class OsUpdatePolicyDeviceCounts {

    int deviceCount;
    int enabledPolicyDeviceCount;
    int enabledPolicyCount;
    int disabledPolicyDeviceCount;
    int noPolicyDeviceCount;
    int notManageableDeviceCount;
}
