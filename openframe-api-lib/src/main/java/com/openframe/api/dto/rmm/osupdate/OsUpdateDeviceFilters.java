package com.openframe.api.dto.rmm.osupdate;

import lombok.Builder;
import lombok.Value;

import java.util.List;

@Value
@Builder
public class OsUpdateDeviceFilters {

    List<OsUpdateFilterOption> statuses;
    Integer filteredCount;
    Integer notManageableDeviceCount;
}
