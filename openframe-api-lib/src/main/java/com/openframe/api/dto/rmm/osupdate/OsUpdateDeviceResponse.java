package com.openframe.api.dto.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsUpdateDeviceStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdateDeviceResponse {

    private String machineId;
    private OsUpdateDeviceStatus status;
    private Instant pendingSince;
    private Instant installedAt;
    private Instant lastInstallFailedAt;
    private String lastInstallErrorCode;
    private Instant lastScanAt;
    private String cursor;
}
