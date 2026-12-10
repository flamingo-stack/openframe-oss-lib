package com.openframe.api.dto.rmm.osupdate;

import lombok.Builder;
import lombok.Value;

@Value
@Builder
public class OsUpdateOnDeviceWithHostnameResponse {

    OsUpdateOnDeviceResponse osUpdateOnDevice;
    // null = the device is gone from the machines.
    String hostname;
}
