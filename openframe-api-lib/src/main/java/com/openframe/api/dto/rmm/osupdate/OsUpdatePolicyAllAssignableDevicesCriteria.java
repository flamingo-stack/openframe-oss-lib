package com.openframe.api.dto.rmm.osupdate;

import com.openframe.api.dto.device.DeviceFilterCriteria;
import lombok.Builder;
import lombok.Value;

@Value
@Builder
public class OsUpdatePolicyAllAssignableDevicesCriteria {

    // Null = no filter.
    DeviceFilterCriteria deviceFilterCriteria;
    String search;
}
