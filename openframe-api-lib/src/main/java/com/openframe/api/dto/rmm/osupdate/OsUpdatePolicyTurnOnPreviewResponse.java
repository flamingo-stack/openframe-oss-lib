package com.openframe.api.dto.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdatePolicyTurnOnPreviewResponse {

    // The stored policies first, as they were created, then the new ones. Empty = no device to place.
    private List<OsUpdatePolicyTurnOnTargetResponse> targets;

    // The not manageable devices first.
    private List<OsUpdatePolicyTurnOnLeftOutDeviceResponse> leftOutDevices;
}
