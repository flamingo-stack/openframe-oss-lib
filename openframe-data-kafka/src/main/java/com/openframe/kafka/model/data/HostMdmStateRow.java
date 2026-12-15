package com.openframe.kafka.model.data;

import com.openframe.kafka.model.debezium.CommonDebeziumMessage;
import lombok.Value;

import java.time.Instant;
import java.util.Optional;

@Value
public class HostMdmStateRow {

    public static final String TABLE = "openframe_host_mdm";

    private static final String MDM_ENROLLED = "mdm_enrolled";
    private static final String MDM_NAME = "mdm_name";
    private static final String IS_SERVER = "is_server";
    private static final String WINDOWS_EDITION_ID = "windows_edition_id";
    private static final String ENROLL_ERROR = "enroll_error";
    private static final String BITLOCKER_CONVERSION_STATUS = "bitlocker_conversion_status";
    private static final String BITLOCKER_PROTECTION_STATUS = "bitlocker_protection_status";
    private static final String LAST_MDM_CHECKIN_AT = "last_mdm_checkin_at";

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

    public static Optional<HostMdmStateRow> read(CommonDebeziumMessage message) {
        return FleetHostRowChange.read(message, TABLE)
                .filter(change -> !change.deleted())
                .map(HostMdmStateRow::of);
    }

    private static HostMdmStateRow of(FleetHostRowChange change) {
        return new HostMdmStateRow(
                change.teamId(),
                change.hostId(),
                change.column(MDM_ENROLLED).flag().orElse(null),
                change.column(MDM_NAME).text().orElse(null),
                change.column(IS_SERVER).flag().orElse(null),
                change.column(WINDOWS_EDITION_ID).text().orElse(null),
                change.column(ENROLL_ERROR).text().orElse(null),
                change.column(BITLOCKER_CONVERSION_STATUS).integer().orElse(null),
                change.column(BITLOCKER_PROTECTION_STATUS).integer().orElse(null),
                change.column(LAST_MDM_CHECKIN_AT).timestamp().orElse(null),
                change.changedAt());
    }
}
