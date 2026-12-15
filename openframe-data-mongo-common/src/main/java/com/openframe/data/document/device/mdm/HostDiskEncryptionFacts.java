package com.openframe.data.document.device.mdm;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.Optional;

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

    public boolean encryptionRequired() {
        return !removed && required;
    }

    public Optional<String> error() {
        return removed ? Optional.empty() : textOf(clientError);
    }

    public Optional<Instant> recoveryKeyStoredAt() {
        return removed ? Optional.empty() : Optional.ofNullable(keyStoredAt);
    }

    public Optional<String> recoveryKeyId() {
        return removed ? Optional.empty() : textOf(keyProtectorId);
    }

    private static Optional<String> textOf(String value) {
        return Optional.ofNullable(value).map(String::strip).filter(text -> !text.isEmpty());
    }
}
