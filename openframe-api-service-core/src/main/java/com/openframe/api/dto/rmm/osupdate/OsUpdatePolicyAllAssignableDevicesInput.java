package com.openframe.api.dto.rmm.osupdate;

import com.openframe.api.dto.device.DeviceFilterInput;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdatePolicyAllAssignableDevicesInput {

    private DeviceFilterInput filter;
    private String search;
}
