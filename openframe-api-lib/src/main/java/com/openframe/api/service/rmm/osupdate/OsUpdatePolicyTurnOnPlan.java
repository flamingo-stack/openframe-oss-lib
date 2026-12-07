package com.openframe.api.service.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.DeviceOsState;
import lombok.Builder;
import lombok.Value;

import java.util.List;

// What "Turn On for All" does with the devices no policy names.
@Value
@Builder
public class OsUpdatePolicyTurnOnPlan {

    // The stored policies first, as they were created, then the new ones.
    List<OsUpdatePolicyTurnOnTarget> targets;

    // Left out: we cannot manage their updates.
    List<DeviceOsState> notManageableDeviceOsStates;

    // Left out: their agent does not report whether they are workstations or servers.
    List<DeviceOsState> productTypeNotReportedDeviceOsStates;
}
