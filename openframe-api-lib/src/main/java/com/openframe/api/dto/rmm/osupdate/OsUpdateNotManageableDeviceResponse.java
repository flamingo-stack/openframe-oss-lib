package com.openframe.api.dto.rmm.osupdate;

import lombok.Builder;
import lombok.Value;

import java.util.List;

@Value
@Builder
public class OsUpdateNotManageableDeviceResponse {

    private String machineId;
    // As the agent names them. Empty = it named none.
    private List<String> reasons;
}
