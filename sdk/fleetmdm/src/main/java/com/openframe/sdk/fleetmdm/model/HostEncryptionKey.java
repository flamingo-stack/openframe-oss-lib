package com.openframe.sdk.fleetmdm.model;

import java.time.Instant;
import java.util.Objects;

/**
 * A host's BitLocker recovery key as Fleet returns it, with its Key ID when fleetd sent one. {@link #toString()} hides
 * the key.
 */
public record HostEncryptionKey(String key, Instant storedAt, String keyProtectorId) {

    public HostEncryptionKey {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(storedAt, "storedAt");
    }

    @Override
    public String toString() {
        return "HostEncryptionKey[key=<hidden>, storedAt=" + storedAt + ", keyProtectorId=" + keyProtectorId + "]";
    }
}
