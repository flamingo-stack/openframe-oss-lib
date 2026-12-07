package com.openframe.api.dto.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsUpdateManageability;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

// A device with no policy that "Turn On for All" does not place.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdatePolicyTurnOnLeftOutDeviceResponse {

    private String machineId;

    private OsUpdatePolicyTurnOnLeftOutReason reason;

    // As the device reported it. Null = it did not report it.
    private OsUpdateManageability manageability;
}
