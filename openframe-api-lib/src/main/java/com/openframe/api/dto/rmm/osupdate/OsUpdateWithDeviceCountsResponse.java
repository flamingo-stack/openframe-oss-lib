package com.openframe.api.dto.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdateWithDeviceCountsResponse {

    private OsUpdateResponse osUpdate;
    private OsUpdateDeviceCounts deviceCounts;
}
