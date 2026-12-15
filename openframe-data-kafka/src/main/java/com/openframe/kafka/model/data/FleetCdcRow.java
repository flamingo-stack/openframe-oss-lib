package com.openframe.kafka.model.data;

import com.openframe.kafka.model.debezium.CommonDebeziumMessage;
import com.openframe.kafka.model.debezium.DebeziumMessage.Payload;
import com.openframe.kafka.model.debezium.DebeziumMessage.Payload.Source;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.Set;

final class FleetCdcRow {

    static final String DELETE_OPERATION = "d";
    private static final Set<String> OPERATIONS = Set.of("c", "u", "r", DELETE_OPERATION);
    private static final String TEAM_ID_COLUMN = "team_id";
    private static final String HOST_ID_COLUMN = "host_id";
    private static final String UPDATED_AT_COLUMN = "updated_at";

    private final Payload<JsonNode> payload;
    private final JsonNode row;

    private FleetCdcRow(Payload<JsonNode> payload, JsonNode row) {
        this.payload = payload;
        this.row = row;
    }

    static Optional<FleetCdcRow> read(CommonDebeziumMessage message, String table) {
        Payload<JsonNode> payload = message == null ? null : message.getPayload();
        if (payload == null || !isOfTable(payload, table)) {
            return Optional.empty();
        }
        boolean deleted = DELETE_OPERATION.equals(payload.getOperation());
        JsonNode row = deleted ? payload.getBefore() : payload.getAfter();
        if (row == null || !row.isObject()) {
            return Optional.empty();
        }
        FleetCdcRow read = new FleetCdcRow(payload, row);
        boolean owned = read.teamId() > 0 && read.hostId() > 0 && read.changedAt() != null;
        return owned ? Optional.of(read) : Optional.empty();
    }

    boolean deleted() {
        return DELETE_OPERATION.equals(payload.getOperation());
    }

    long teamId() {
        return positive(TEAM_ID_COLUMN);
    }

    long hostId() {
        return positive(HOST_ID_COLUMN);
    }

    Instant changedAt() {
        Instant sourceTime = sourceTime();
        Instant updatedAt = instant(UPDATED_AT_COLUMN);
        if (deleted()) {
            return deletedAt(sourceTime, updatedAt);
        }
        return updatedAt == null ? sourceTime : updatedAt;
    }

    // The binlog time has only milliseconds, so a delete in the same millisecond as the row's last update still orders after it
    private static Instant deletedAt(Instant sourceTime, Instant lastUpdatedAt) {
        if (lastUpdatedAt == null) {
            return sourceTime;
        }
        Instant afterLastUpdate = lastUpdatedAt.plus(1, ChronoUnit.MICROS);
        if (sourceTime == null || sourceTime.isBefore(afterLastUpdate)) {
            return afterLastUpdate;
        }
        return sourceTime;
    }

    String text(String column) {
        JsonNode field = row.path(column);
        return field.isString() ? field.asString() : null;
    }

    Boolean bool(String column) {
        JsonNode field = row.path(column);
        if (field.isBoolean()) {
            return field.asBoolean();
        }
        if (field.isIntegralNumber()) {
            return field.asLong() != 0;
        }
        return null;
    }

    Integer integer(String column) {
        JsonNode field = row.path(column);
        return field.isIntegralNumber() && field.canConvertToInt() ? field.asInt() : null;
    }

    Instant instant(String column) {
        JsonNode field = row.path(column);
        if (field.isString()) {
            return parsed(field.asString());
        }
        if (field.isIntegralNumber() && field.asLong() > 0) {
            return Instant.EPOCH.plus(field.asLong(), ChronoUnit.MICROS);
        }
        return null;
    }

    private long positive(String column) {
        JsonNode node = row.path(column);
        if (!node.isIntegralNumber() || !node.canConvertToLong()) {
            return 0L;
        }
        return Math.max(0L, node.asLong());
    }

    private Instant sourceTime() {
        Source source = payload.getSource();
        Long sourceTime = source == null ? null : source.getTimestamp();
        if (sourceTime != null && sourceTime > 0) {
            return Instant.ofEpochMilli(sourceTime);
        }
        Long emitTime = payload.getTimestamp();
        return emitTime != null && emitTime > 0 ? Instant.ofEpochMilli(emitTime) : null;
    }

    private static boolean isOfTable(Payload<JsonNode> payload, String table) {
        Source source = payload.getSource();
        String operation = payload.getOperation();
        return source != null && table.equals(source.getTable()) && operation != null && OPERATIONS.contains(operation);
    }

    private static Instant parsed(String value) {
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
