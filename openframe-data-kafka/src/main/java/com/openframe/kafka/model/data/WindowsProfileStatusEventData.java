package com.openframe.kafka.model.data;

import com.fasterxml.jackson.annotation.JsonTypeName;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** Carries a Fleet profile status to the workspace that owns the PC. */
@Data
@AllArgsConstructor
@NoArgsConstructor
@JsonTypeName("WindowsProfileStatusEventData")
public class WindowsProfileStatusEventData {

    public static final String INSTALL_OPERATION = "install";
    public static final String REMOVE_OPERATION = "remove";
    public static final String PENDING_STATUS = "pending";
    public static final String VERIFYING_STATUS = "verifying";
    public static final String VERIFIED_STATUS = "verified";
    public static final String FAILED_STATUS = "failed";

    private String tenantId;
    private String profileUuid;
    private String profileName;
    private long fleetHostId;
    private String sourcePosition;
    private Instant occurredAt;
    private boolean snapshot;
    private String operationType;
    private String status;
    private String detail;
    private boolean deleted;
}
