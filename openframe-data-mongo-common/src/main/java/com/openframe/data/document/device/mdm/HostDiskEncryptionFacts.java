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
public class HostDiskEncryptionFacts {
    private boolean required;
    private String clientError;
    private Instant keyStoredAt;
    private String keyProtectorId;
    private Instant fleetUpdatedAt;
    // Fleet deleted the row: the PC is no longer required to encrypt and its key is gone
    private boolean removed;
}
