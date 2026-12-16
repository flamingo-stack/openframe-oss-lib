package com.openframe.kafka.model.data;

import com.openframe.kafka.model.debezium.CommonDebeziumMessage;
import com.openframe.kafka.model.debezium.DebeziumMessage.Payload;
import com.openframe.kafka.model.debezium.DebeziumMessage.Payload.Source;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
final class FleetHostRowChange {

    private static final String TEAM_ID = "team_id";
    private static final String HOST_ID = "host_id";
    private static final String UPDATED_AT = "updated_at";

    private final CdcOperation operation;
    private final JsonNode row;
    private final long teamId;
    private final long hostId;
    private final Instant changedAt;

    static Optional<FleetHostRowChange> read(CommonDebeziumMessage message, String table) {
        return Optional.ofNullable(message)
                .map(CommonDebeziumMessage::getPayload)
                .filter(payload -> isOf(payload, table))
                .flatMap(FleetHostRowChange::of);
    }

    boolean deleted() {
        return operation.deletes();
    }

    long teamId() {
        return teamId;
    }

    long hostId() {
        return hostId;
    }

    Instant changedAt() {
        return changedAt;
    }

    CdcColumn column(String name) {
        return new CdcColumn(row.path(name));
    }

    private static Optional<FleetHostRowChange> of(Payload<JsonNode> payload) {
        return CdcOperation.of(payload.getOperation())
                .flatMap(operation -> operation.rowOf(payload)
                        .flatMap(row -> of(operation, row, payload)));
    }

    private static Optional<FleetHostRowChange> of(CdcOperation operation, JsonNode row, Payload<JsonNode> payload) {
        Optional<Instant> committedAt = committedAt(payload);
        Optional<Instant> updatedAt = new CdcColumn(row.path(UPDATED_AT)).timestamp();
        return new CdcColumn(row.path(TEAM_ID)).id()
                .flatMap(teamId -> new CdcColumn(row.path(HOST_ID)).id()
                        .flatMap(hostId -> changedAt(operation, committedAt, updatedAt)
                                .map(changedAt -> new FleetHostRowChange(operation, row, teamId, hostId, changedAt))));
    }

    private static boolean isOf(Payload<JsonNode> payload, String table) {
        Source source = payload.getSource();
        return source != null && table.equals(source.getTable());
    }

    private static Optional<Instant> committedAt(Payload<JsonNode> payload) {
        Optional<Long> sourceTime = Optional.ofNullable(payload.getSource()).map(Source::getTimestamp)
                .filter(millis -> millis > 0);
        return sourceTime.or(() -> Optional.ofNullable(payload.getTimestamp()).filter(millis -> millis > 0))
                .map(Instant::ofEpochMilli);
    }

    private static Optional<Instant> changedAt(CdcOperation operation, Optional<Instant> committedAt,
                                               Optional<Instant> updatedAt) {
        if (!operation.deletes() || updatedAt.isEmpty()) {
            return updatedAt.or(() -> committedAt);
        }
        Instant afterLastUpdate = updatedAt.get().plus(1, ChronoUnit.MICROS);
        return Optional.of(committedAt.filter(at -> !at.isBefore(afterLastUpdate)).orElse(afterLastUpdate));
    }
}
