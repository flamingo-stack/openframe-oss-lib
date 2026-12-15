package com.openframe.kafka.model.data;

import com.openframe.kafka.model.debezium.CommonDebeziumMessage;
import com.openframe.kafka.model.debezium.DebeziumMessage.Payload;
import com.openframe.kafka.model.debezium.DebeziumMessage.Payload.Source;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

final class FleetHostRowChange {

    private final CdcOperation operation;
    private final JsonNode row;
    private final long teamId;
    private final long hostId;
    private final Instant changedAt;

    private FleetHostRowChange(CdcOperation operation, JsonNode row, long teamId, long hostId, Instant changedAt) {
        this.operation = operation;
        this.row = row;
        this.teamId = teamId;
        this.hostId = hostId;
        this.changedAt = changedAt;
    }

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
        Optional<CdcOperation> operation = CdcOperation.of(payload.getOperation());
        Optional<JsonNode> row = operation.flatMap(op -> op.rowOf(payload));
        if (operation.isEmpty() || row.isEmpty()) {
            return Optional.empty();
        }
        CdcColumn team = new CdcColumn(row.get().path("team_id"));
        CdcColumn host = new CdcColumn(row.get().path("host_id"));
        Optional<Instant> updatedAt = new CdcColumn(row.get().path("updated_at")).timestamp();
        Optional<Instant> changedAt = changedAt(operation.get(), committedAt(payload), updatedAt);
        if (team.id().isEmpty() || host.id().isEmpty() || changedAt.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new FleetHostRowChange(operation.get(), row.get(), team.id().get(), host.id().get(),
                changedAt.get()));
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

    // The binlog time has only milliseconds, so a delete in the same millisecond as the row's last update still orders after it
    private static Optional<Instant> changedAt(CdcOperation operation, Optional<Instant> committedAt,
                                               Optional<Instant> updatedAt) {
        if (!operation.deletes() || updatedAt.isEmpty()) {
            return updatedAt.or(() -> committedAt);
        }
        Instant afterLastUpdate = updatedAt.get().plus(1, ChronoUnit.MICROS);
        return Optional.of(committedAt.filter(at -> !at.isBefore(afterLastUpdate)).orElse(afterLastUpdate));
    }
}
