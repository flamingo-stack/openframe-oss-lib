package com.openframe.stream.mapping;

import com.openframe.kafka.model.debezium.DebeziumMessage;
import com.openframe.stream.model.fleet.FleetHostSoftwareEvent;
import com.openframe.stream.model.fleet.FleetHostSoftwareRow;
import com.openframe.stream.model.fleet.FleetRowOperation;
import com.openframe.stream.model.fleet.debezium.DeserializedDebeziumMessage;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class FleetHostSoftwareEventMapper {

    private static final String SNAPSHOT_COMMIT = "snapshot";

    private final ObjectMapper objectMapper;

    public FleetHostSoftwareEvent toEvent(DeserializedDebeziumMessage message) {
        DebeziumMessage.Payload<JsonNode> payload = message.getPayload();
        String operationCode = payload.getOperation();
        JsonNode rowBefore = payload.getBefore();
        JsonNode rowAfter = payload.getAfter();

        FleetRowOperation operation = FleetRowOperation.ofCode(operationCode);
        String commit = operation == FleetRowOperation.SNAPSHOT_READ ? SNAPSHOT_COMMIT : commitOf(payload);
        FleetHostSoftwareRow before = toRow(rowBefore);
        FleetHostSoftwareRow after = toRow(rowAfter);
        return FleetHostSoftwareEvent.builder()
                .operation(operation)
                .commit(commit)
                .before(before)
                .after(after)
                .build();
    }

    private FleetHostSoftwareRow toRow(JsonNode row) {
        return objectMapper.convertValue(row, FleetHostSoftwareRow.class);
    }

    private static String commitOf(DebeziumMessage.Payload<JsonNode> payload) {
        Optional<DebeziumMessage.Payload.Source> source = Optional.ofNullable(payload.getSource());
        Optional<String> transactionId = source.map(DebeziumMessage.Payload.Source::getGtid)
                .filter(StringUtils::isNotBlank);
        Optional<Long> committedAt = source.map(DebeziumMessage.Payload.Source::getTimestamp)
                .or(() -> Optional.ofNullable(payload.getTimestamp()));
        return transactionId
                .or(() -> committedAt.map(String::valueOf))
                .orElseGet(FleetHostSoftwareEventMapper::uniqueCommit);
    }

    private static String uniqueCommit() {
        return UUID.randomUUID().toString();
    }
}
