package com.openframe.sdk.fleetmdm.model;

import java.time.Instant;
import java.util.Objects;

public record HostEncryptionKey(String key, Instant storedAt) {

    public HostEncryptionKey {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(storedAt, "storedAt");
    }

    @Override
    public String toString() {
        return "HostEncryptionKey[key=<hidden>, storedAt=" + storedAt + "]";
    }
}
