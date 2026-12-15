package com.openframe.kafka.model.data;

import com.openframe.kafka.model.debezium.CommonDebeziumMessage;
import lombok.Value;

import java.time.Instant;
import java.util.Optional;

@Value
public class HostMdmStateRow {

    public static final String TABLE = "openframe_host_mdm";

    long teamId;
    long fleetHostId;
    Boolean enrolled;
    String mdmName;
    Boolean server;
    String editionId;
    String enrollError;
    Integer bitLockerConversionStatus;
    Integer bitLockerProtectionStatus;
    Instant lastCheckInAt;
    Instant updatedAt;

    // A deleted row is a deleted host: its machine goes through the host's own deletion, so it is not read here
    public static Optional<HostMdmStateRow> read(CommonDebeziumMessage message) {
        return FleetHostRowChange.read(message, TABLE)
                .filter(change -> !change.deleted())
                .map(HostMdmStateRow::of);
    }

    private static HostMdmStateRow of(FleetHostRowChange change) {
        return new HostMdmStateRow(
                change.teamId(),
                change.hostId(),
                change.column("mdm_enrolled").flag().orElse(null),
                change.column("mdm_name").text().orElse(null),
                change.column("is_server").flag().orElse(null),
                change.column("windows_edition_id").text().orElse(null),
                change.column("enroll_error").text().orElse(null),
                change.column("bitlocker_conversion_status").integer().orElse(null),
                change.column("bitlocker_protection_status").integer().orElse(null),
                change.column("last_mdm_checkin_at").timestamp().orElse(null),
                change.changedAt());
    }
}
