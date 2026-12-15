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
        return FleetCdcRow.read(message, TABLE)
                .filter(row -> !row.deleted())
                .map(HostMdmStateRow::of);
    }

    private static HostMdmStateRow of(FleetCdcRow row) {
        return new HostMdmStateRow(row.teamId(), row.hostId(), row.bool("mdm_enrolled"), row.text("mdm_name"),
                row.bool("is_server"), row.text("windows_edition_id"), row.text("enroll_error"),
                row.integer("bitlocker_conversion_status"), row.integer("bitlocker_protection_status"),
                row.instant("last_mdm_checkin_at"), row.changedAt());
    }
}
