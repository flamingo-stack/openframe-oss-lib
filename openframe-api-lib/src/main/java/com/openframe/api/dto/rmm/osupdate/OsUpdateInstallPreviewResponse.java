package com.openframe.api.dto.rmm.osupdate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

// What an install request would send now.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdateInstallPreviewResponse {

    // The update on the most devices first. Empty = nothing to send.
    private List<OsUpdateInstallPreviewUpdateResponse> updates;

    private int deviceCount;

    // Of deviceCount: the devices that get the command at once.
    private int onlineDeviceCount;

    // Of deviceCount: the devices that get the command when they are back.
    private int offlineDeviceCount;
}
