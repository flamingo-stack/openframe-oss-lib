package com.openframe.api.dto.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdateOnDeviceWithHostnameResponse {

    private OsUpdateOnDeviceResponse osUpdateOnDevice;
    // null = the device is gone from the machines.
    private String hostname;
}
