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
        return FleetCdcRow.read(message, TABLE).map(HostDiskEncryptionRow::of);
    }

    private static HostDiskEncryptionRow of(FleetCdcRow row) {
        Boolean required = row.bool("required");
        return new HostDiskEncryptionRow(row.teamId(), row.hostId(), Boolean.TRUE.equals(required),
                row.text("client_error"), row.instant("key_stored_at"), row.text("key_protector_id"),
                row.changedAt(), row.deleted());
    }
}
