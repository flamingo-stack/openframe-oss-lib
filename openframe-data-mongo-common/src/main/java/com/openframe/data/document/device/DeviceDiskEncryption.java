package com.openframe.data.document.device;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class DeviceDiskEncryption {
    private boolean required;
    private String error;
    private boolean recoveryKeyStored;
    private Instant recoveryKeyStoredAt;
    private String keyProtectorId;
    private Instant requirementUpdatedAt;
    private Boolean bitLockerOn;
    private BitLockerConversionStatus conversionStatus;
    private Instant recoveryKeyLastViewedAt;
    private String recoveryKeyLastViewedBy;
}
