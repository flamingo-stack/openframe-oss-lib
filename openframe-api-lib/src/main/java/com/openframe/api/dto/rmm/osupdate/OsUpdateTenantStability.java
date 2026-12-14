package com.openframe.api.dto.rmm.osupdate;

import lombok.Builder;
import lombok.Value;

// How stable the devices of the tenant were after installing one update.
@Value
@Builder
public class OsUpdateTenantStability {

    public static final OsUpdateTenantStability NONE = OsUpdateTenantStability.builder().build();

    int ratedDeviceCount;
    int collectingDeviceCount;
    // Null = no device is rated.
    Double medianScore;
    int worseDeviceCount;
    int blueScreens;
    double expectedBlueScreens;
    boolean problem;
}
