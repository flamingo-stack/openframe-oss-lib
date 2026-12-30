package com.openframe.stream.mapping;

import com.openframe.kafka.model.debezium.DebeziumMessage;
import com.openframe.stream.model.fleet.FleetRowEvent;
import com.openframe.stream.model.fleet.FleetRowOperation;
import com.openframe.stream.model.fleet.FleetSoftwareTable;
import com.openframe.stream.model.fleet.debezium.DeserializedDebeziumMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@RequiredArgsConstructor
public class FleetRowEventMapper {

    private final ObjectMapper objectMapper;

    public FleetSoftwareTable tableOf(DeserializedDebeziumMessage message) {
        DebeziumMessage.Payload.Source source = message.getPayload().getSource();
        String tableName = source.getTable();
        return FleetSoftwareTable.ofTableName(tableName);
    }

    public <T> FleetRowEvent<T> toEvent(DeserializedDebeziumMessage message, Class<T> rowType) {
        DebeziumMessage.Payload<JsonNode> payload = message.getPayload();
        String operationCode = payload.getOperation();
        JsonNode rowBefore = payload.getBefore();
        JsonNode rowAfter = payload.getAfter();

        FleetRowOperation operation = FleetRowOperation.ofCode(operationCode);
        T before = objectMapper.convertValue(rowBefore, rowType);
        T after = objectMapper.convertValue(rowAfter, rowType);
        return FleetRowEvent.<T>builder()
                .operation(operation)
                .before(before)
                .after(after)
                .build();
    }
}
