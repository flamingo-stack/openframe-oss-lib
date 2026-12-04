package com.openframe.api.dto.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsUpdateDeviceStatus;
import lombok.Builder;
import lombok.Value;

import java.time.Instant;

@Value
@Builder
public class DeviceOsUpdateResponse {

    private String identifier;
    // Null = the updates of the tenant do not have it: the device installed it without reporting it as pending.
    private OsUpdateResponse osUpdate;
    // Of osUpdate, else as the install history of the device names it. Null = neither names it.
    private String title;
    private OsUpdateDeviceStatus status;
    private Instant pendingSince;
    private Instant installedAt;
    private Instant lastInstallFailedAt;
    private String lastInstallErrorCode;
}
