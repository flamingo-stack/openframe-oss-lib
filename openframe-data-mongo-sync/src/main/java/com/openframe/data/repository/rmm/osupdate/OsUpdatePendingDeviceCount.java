package com.openframe.data.repository.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdatePendingDeviceCount {

    // The key the aggregation groups by.
    @Id
    private String identifier;
    private long deviceCount;
    // Of deviceCount: the devices whose latest install of the update failed.
    private long failedDeviceCount;
}
