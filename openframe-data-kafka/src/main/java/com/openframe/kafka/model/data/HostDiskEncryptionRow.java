package com.openframe.kafka.model.data;

import com.openframe.kafka.model.debezium.CommonDebeziumMessage;
import lombok.Value;

import java.time.Instant;
import java.util.Optional;

@Value
public class HostDiskEncryptionRow {

    public static final String TABLE = "openframe_host_disk_encryption";

    long teamId;
    long fleetHostId;
    boolean required;
    String clientError;
    Instant keyStoredAt;
    String keyProtectorId;
    Instant updatedAt;
    boolean deleted;

    public static Optional<HostDiskEncryptionRow> read(CommonDebeziumMessage message) {
        return FleetHostRowChange.read(message, TABLE).map(HostDiskEncryptionRow::of);
    }

    private static HostDiskEncryptionRow of(FleetHostRowChange change) {
        return new HostDiskEncryptionRow(
                change.teamId(),
                change.hostId(),
                change.column("required").flag().orElse(false),
                change.column("client_error").text().orElse(null),
                change.column("key_stored_at").timestamp().orElse(null),
                change.column("key_protector_id").text().orElse(null),
                change.changedAt(),
                change.deleted());
    }
}
