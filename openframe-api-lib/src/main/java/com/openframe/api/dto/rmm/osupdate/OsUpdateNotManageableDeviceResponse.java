package com.openframe.api.dto.rmm.osupdate;

import lombok.Builder;
import lombok.Value;

import java.util.List;

/** Describes a device left without an update policy in the Turn On for All preview and why it was excluded. */
@Value
@Builder
public class OsUpdateNotManageableDeviceResponse {

    private String machineId;
    // As the agent names them. Empty = it named none.
    private List<String> reasons;
}
