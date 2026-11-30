package com.openframe.data.repository.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

// A device whose latest install of the update failed.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FailedOsUpdateInstall {

    private String identifier;
    private String machineId;
}
