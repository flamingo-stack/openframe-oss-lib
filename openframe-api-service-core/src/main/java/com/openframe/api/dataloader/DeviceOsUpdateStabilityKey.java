package com.openframe.api.dataloader;

import lombok.Builder;
import lombok.Value;

@Value
@Builder
public class DeviceOsUpdateStabilityKey {

    String machineId;
    String identifier;
}
