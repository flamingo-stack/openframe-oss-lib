package com.openframe.api.dto.mdm;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MdmPlatformStatus {

    private MdmPlatform platform;
    private boolean connected;
    private int enrolledDevices;
}
