package com.openframe.api.dto.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
import com.openframe.data.document.rmm.osupdate.OsUpdateScanState;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdateOnDeviceResponse {

    private String machineId;
    private String identifier;
    private OsUpdateOnDeviceStatus status;
    private Instant pendingSince;
    private Instant installedAt;
    private Instant lastInstallFailedAt;
    private String lastInstallErrorCode;
    private int failedInstallCount;
    private Instant lastScanAt;
    private OsUpdateScanState scanState;
    private String cursor;
}
