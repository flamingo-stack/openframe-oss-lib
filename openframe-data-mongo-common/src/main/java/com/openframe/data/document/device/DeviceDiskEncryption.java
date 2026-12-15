package com.openframe.data.document.device;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** Records whether the device’s system-drive recovery key is on file and when it was stored. */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class DeviceDiskEncryption {
    private boolean recoveryKeyStored;
    private Instant recoveryKeyStoredAt;
}
