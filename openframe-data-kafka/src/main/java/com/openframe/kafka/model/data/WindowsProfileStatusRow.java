package com.openframe.kafka.model.data;

import com.openframe.kafka.model.debezium.CommonDebeziumMessage;
import com.openframe.kafka.model.debezium.DebeziumMessage.Payload.Source;
import com.openframe.kafka.model.debezium.DebeziumMessage.Payload;
import lombok.Value;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.openframe.kafka.model.data.WindowsProfileStatusEventData.FAILED_STATUS;
import static com.openframe.kafka.model.data.WindowsProfileStatusEventData.INSTALL_OPERATION;
import static com.openframe.kafka.model.data.WindowsProfileStatusEventData.PENDING_STATUS;
import static com.openframe.kafka.model.data.WindowsProfileStatusEventData.REMOVE_OPERATION;
import static com.openframe.kafka.model.data.WindowsProfileStatusEventData.VERIFIED_STATUS;
import static com.openframe.kafka.model.data.WindowsProfileStatusEventData.VERIFYING_STATUS;

/** Reads the Windows profile delivery status Fleet recorded for a PC. */
@Value
public class WindowsProfileStatusRow {

    private static final String STATUS_TABLE = "host_mdm_windows_profiles";
    private static final String CREATE_OPERATION = "c";
    private static final String UPDATE_OPERATION = "u";
    private static final String DELETE_OPERATION = "d";
    private static final String READ_OPERATION = "r";
    private static final Set<String> OPERATIONS = Set.of(CREATE_OPERATION, UPDATE_OPERATION, READ_OPERATION, DELETE_OPERATION);
    private static final Set<String> STATUSES = Set.of(PENDING_STATUS, VERIFYING_STATUS, VERIFIED_STATUS, FAILED_STATUS);
    private static final Set<String> PROFILE_OPERATIONS = Set.of(INSTALL_OPERATION, REMOVE_OPERATION);
    private static final String TEAM_ID_COLUMN = "team_id";
    private static final String HOST_ID_COLUMN = "host_id";
    private static final String PROFILE_UUID_COLUMN = "profile_uuid";
    private static final String PROFILE_NAME_COLUMN = "profile_name";
    private static final String OPERATION_TYPE_COLUMN = "operation_type";
    private static final String STATUS_COLUMN = "status";
    private static final String DETAIL_COLUMN = "detail";
    private static final String UPDATED_AT_COLUMN = "updated_at";
    private static final String INCREMENTAL_SNAPSHOT = "incremental";
    private static final String SNAPSHOT_POSITION = "snapshot";
    private static final String BINLOG_POSITION_FORMAT = "%019d:%019d:%019d:%010d";
    private static final Pattern WINDOWS_PROFILE_ID =
            Pattern.compile("w[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    private static final Pattern BINLOG_FILE_NUMBER = Pattern.compile("\\.([0-9]{1,18})$");

    private final long teamId;
    private final String profileUuid;
    private final String profileName;
    private final long fleetHostId;
    private final String sourcePosition;
    private final Instant occurredAt;
    private final boolean snapshot;
    private final String operationType;
    private final String status;
    private final String detail;
    private final boolean deleted;

    public static Optional<WindowsProfileStatusRow> read(CommonDebeziumMessage message) {
        Payload<JsonNode> payload = message == null ? null : message.getPayload();
        if (payload == null || !hasSupportedSource(payload)) {
            return Optional.empty();
        }
        String operation = payload.getOperation();
        boolean deleted = DELETE_OPERATION.equals(operation);
        boolean snapshot = READ_OPERATION.equals(operation);
        JsonNode row = deleted ? payload.getBefore() : payload.getAfter();
        if (row == null || !row.isObject()) {
            return Optional.empty();
        }
        return readRow(payload, row, deleted, snapshot);
    }

    private static Optional<WindowsProfileStatusRow> readRow(
            Payload<JsonNode> payload, JsonNode row, boolean deleted, boolean snapshot) {
        long teamId = positiveId(row.path(TEAM_ID_COLUMN));
        long hostId = positiveId(row.path(HOST_ID_COLUMN));
        String profileUuid = text(row, PROFILE_UUID_COLUMN);
        if (teamId == 0 || hostId == 0 || !isWindowsProfileId(profileUuid)) {
            return Optional.empty();
        }
        String operationType = text(row, OPERATION_TYPE_COLUMN);
        String status = text(row, STATUS_COLUMN);
        if (!deleted && (!isProfileOperation(operationType) || !isKnownStatus(status))) {
            return Optional.empty();
        }
        long timestamp = eventTime(payload, snapshot);
        if (timestamp <= 0) {
            return Optional.empty();
        }
        String detail = text(row, DETAIL_COLUMN);
        String profileName = text(row, PROFILE_NAME_COLUMN);
        Instant occurredAt = occurredAt(row, timestamp, deleted);
        return sourcePosition(payload.getSource(), snapshot, timestamp)
                .map(position -> new WindowsProfileStatusRow(teamId, profileUuid, profileName, hostId, position, occurredAt,
                        snapshot, operationType, status, detail, deleted));
    }

    private static boolean hasSupportedSource(Payload<JsonNode> payload) {
        Source source = payload.getSource();
        String operation = payload.getOperation();
        return source != null && STATUS_TABLE.equals(source.getTable())
                && operation != null && OPERATIONS.contains(operation);
    }

    private static long eventTime(Payload<JsonNode> payload, boolean snapshot) {
        Long sourceTime = payload.getSource().getTimestamp();
        if (sourceTime != null && sourceTime > 0) {
            return sourceTime;
        }
        Long emitTime = payload.getTimestamp();
        return snapshot && emitTime != null ? emitTime : 0L;
    }

    private static Instant occurredAt(JsonNode row, long sourceTimestamp, boolean deleted) {
        Instant sourceTime = Instant.ofEpochMilli(sourceTimestamp);
        long updatedMicros = positiveId(row.path(UPDATED_AT_COLUMN));
        if (updatedMicros == 0) {
            return sourceTime;
        }
        Instant rowUpdatedAt = Instant.EPOCH.plus(updatedMicros, ChronoUnit.MICROS);
        return deleted && sourceTime.isAfter(rowUpdatedAt) ? sourceTime : rowUpdatedAt;
    }

    private static Optional<String> sourcePosition(Source source, boolean snapshot, long timestamp) {
        boolean initialSnapshot = snapshot && !INCREMENTAL_SNAPSHOT.equals(source.getSnapshot());
        if (initialSnapshot) {
            return Optional.of(SNAPSHOT_POSITION);
        }
        String file = source.getBinlogFile();
        Long position = source.getBinlogPosition();
        Integer row = source.getBinlogRow();
        if (file == null || position == null || position < 0 || row == null || row < 0) {
            return Optional.empty();
        }
        Matcher number = BINLOG_FILE_NUMBER.matcher(file);
        if (!number.find()) {
            return Optional.empty();
        }
        long fileNumber = Long.parseLong(number.group(1));
        return Optional.of(String.format(Locale.ROOT, BINLOG_POSITION_FORMAT, timestamp, fileNumber, position, row));
    }

    private static boolean isWindowsProfileId(String profileUuid) {
        return profileUuid != null && WINDOWS_PROFILE_ID.matcher(profileUuid).matches();
    }

    private static boolean isProfileOperation(String operationType) {
        return operationType != null && PROFILE_OPERATIONS.contains(operationType);
    }

    private static boolean isKnownStatus(String status) {
        return status == null || STATUSES.contains(status);
    }

    private static String text(JsonNode row, String name) {
        JsonNode field = row.path(name);
        return field.isString() ? field.asString() : null;
    }

    private static long positiveId(JsonNode node) {
        if (!node.isIntegralNumber() || !node.canConvertToLong()) {
            return 0L;
        }
        return Math.max(0L, node.asLong());
    }
}
