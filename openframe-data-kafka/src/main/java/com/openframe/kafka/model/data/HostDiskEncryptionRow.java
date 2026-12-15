package com.openframe.kafka.model.data;

import com.openframe.kafka.model.debezium.CommonDebeziumMessage;
import lombok.Value;

import java.time.Instant;
import java.util.Optional;

@Value
public class HostDiskEncryptionRow {

    public static final String TABLE = "openframe_host_disk_encryption";

    private static final String REQUIRED = "required";
    private static final String CLIENT_ERROR = "client_error";
    private static final String KEY_STORED_AT = "key_stored_at";
    private static final String KEY_PROTECTOR_ID = "key_protector_id";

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
                change.column(REQUIRED).flag().orElse(false),
                change.column(CLIENT_ERROR).text().orElse(null),
                change.column(KEY_STORED_AT).timestamp().orElse(null),
                change.column(KEY_PROTECTOR_ID).text().orElse(null),
                change.changedAt(),
                change.deleted());
    }
}
