package com.openframe.api.dto.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsUpdateInstallRequestFailure;
import com.openframe.data.document.rmm.osupdate.OsUpdateOnDeviceStatus;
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
    private OsUpdateOnDeviceStatus status;
    private Instant pendingSince;
    private Instant installedAt;
    private Instant lastInstallFailedAt;
    private String lastInstallErrorCode;
    // Null = no install command for the update was lost.
    private OsUpdateInstallRequestFailure lastInstallRequestFailure;
    private Instant lastScanAt;
    private String cursor;
}
