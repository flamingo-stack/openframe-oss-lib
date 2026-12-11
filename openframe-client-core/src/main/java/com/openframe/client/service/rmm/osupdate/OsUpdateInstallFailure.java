package com.openframe.client.service.rmm.osupdate;

import com.openframe.data.document.rmm.osupdate.OsPlatform;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

// An install the device reported as failed.
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OsUpdateInstallFailure {

    private String machineId;
    private OsPlatform platform;
    // OsUpdate.identifier.
    private String identifier;
    // Null = the device gave no code.
    private String errorCode;
    private Instant failedAt;
    // OsUpdateInstallRequestDevice.requestId of the command that failed.
    private String requestId;
    // User.id of the technician who asked for the install. Null = the policy's auto-update.
    private String requestedBy;
}
