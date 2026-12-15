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
    // Fleet's updated_at of the requirement row this was written from; an older row changes nothing
    private Instant requirementUpdatedAt;
    // Null until the PC reports BitLocker
    private Boolean bitLockerOn;
    private BitLockerConversionStatus conversionStatus;
}
