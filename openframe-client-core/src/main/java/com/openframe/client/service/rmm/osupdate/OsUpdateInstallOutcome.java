package com.openframe.client.service.rmm.osupdate;

import lombok.Builder;
import lombok.Value;

import java.time.Instant;

@Value
@Builder
public class OsUpdateInstallOutcome {

    public enum Outcome {
        FAILED,
        RECOVERED
    }

    String tenantId;

    String machineId;

    String organizationId;

    // OsUpdate.id. Null = the update is not in the tenant's list of updates.
    String osUpdateId;

    String identifier;

    // Null = the update is not in the tenant's list of updates.
    String title;

    // Null = no policy names the device.
    String osUpdatePolicyId;

    Outcome outcome;

    // Null = the device gave no code, or the update is installed.
    String errorCode;

    // When the backend received the result or the report that made the change.
    Instant at;
}
