package com.openframe.data.document.device.mdm;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class HostMdmFacts {
    private Boolean enrolled;
    private String mdmName;
    private Boolean server;
    private String editionId;
    private String enrollError;
    private Integer bitLockerConversionStatus;
    private Integer bitLockerProtectionStatus;
    private Instant lastCheckInAt;
    private Instant fleetUpdatedAt;
}
