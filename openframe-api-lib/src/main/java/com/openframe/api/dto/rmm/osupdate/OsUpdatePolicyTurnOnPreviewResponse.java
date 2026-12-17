package com.openframe.api.dto.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

// Numbers only: the devices themselves are those of osUpdatePolicyAssignableDevices.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdatePolicyTurnOnPreviewResponse {

    // The stored policies first, as they were created, then the new ones. Empty = no device to place.
    private List<OsUpdatePolicyTurnOnTargetResponse> targets;

    // Left out: we cannot manage their updates.
    private int notManageableDeviceCount;

    // The devices of notManageableDeviceCount, each with why.
    private List<OsUpdateNotManageableDeviceResponse> notManageableDevices;

    // Left out: their agent does not report whether they are workstations or servers.
    private int productTypeNotReportedDeviceCount;
}
